package com.admin.service.impl;

import com.admin.common.dto.ChainExitHop;
import com.admin.common.dto.ForwardDto;
import com.admin.common.dto.ForwardUpdateDto;
import com.admin.common.dto.ForwardWithTunnelDto;
import com.admin.common.dto.GostDto;
import com.admin.common.dto.TcpPingDiagnosisResult;
import com.admin.common.lang.R;
import com.admin.common.utils.ChainExit;
import com.admin.common.utils.ExitFailover;
import com.admin.common.utils.GostUtil;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.TcpPingDiagnosisUtil;
import com.admin.common.utils.TunnelResolver;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.*;
import com.admin.mapper.ForwardMapper;
import com.admin.service.*;
import com.admin.common.utils.ForwardTargetPolicy;
import com.admin.entity.ViteConfig;
import com.admin.service.ViteConfigService;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import com.admin.entity.ForwardGroup;
import com.admin.service.ForwardGroupService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.alibaba.fastjson.JSONObject;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import javax.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * <p>
 * 端口转发服务实现类
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@Slf4j
@Service
public class ForwardServiceImpl extends ServiceImpl<ForwardMapper, Forward> implements ForwardService {

    // 常量定义
    private static final String GOST_SUCCESS_MSG = "OK";
    private static final String GOST_NOT_FOUND_MSG = "not found";
    private static final int ADMIN_ROLE_ID = 0;
    private static final int TUNNEL_TYPE_PORT_FORWARD = 1;
    private static final int TUNNEL_TYPE_TUNNEL_FORWARD = 2;
    private static final int FORWARD_STATUS_ACTIVE = 1;
    /** hide_in_probe：对所有用户隐藏 */
    private static final int HIDE_FROM_ALL_USERS = 2;
    private static final int FORWARD_STATUS_PAUSED = 0;
    private static final int FORWARD_STATUS_ERROR = -1;
    private static final int TUNNEL_STATUS_ACTIVE = 1;

    private static final long BYTES_TO_GB = 1024L * 1024L * 1024L;
    /** 无套餐、流量用完、账号到期导致不能创建或修改规则时返回的状态码 */
    private static final int RULE_SERVICE_BLOCKED_CODE = 403;
    private static final String TUNNEL_GRANT_EXPIRED = "隧道权限已到期";

    @Resource
    @Lazy
    private TunnelService tunnelService;

    @Resource
    UserTunnelService userTunnelService;

    @Resource
    UserService userService;

    @Resource
    NodeService nodeService;

    @Resource
    @Lazy
    private DeviceGroupService deviceGroupService;

    @Resource
    @Lazy
    private PackagePlanService packagePlanService;

    @Resource
    @Lazy
    private SpeedLimitService speedLimitService;

    @Resource
    @Lazy
    private TunnelResolver tunnelResolver;

    @Resource
    @Lazy
    private com.admin.common.utils.NodeGroupScope nodeGroupScope;

    @Resource
    @Lazy
    private TaskQueueService taskQueueService;

    @Resource
    @Lazy
    private ViteConfigService viteConfigService;

    @Resource
    @Lazy
    private ForwardGroupService forwardGroupService;

    /**
     * 端口分配 -> 落库 这段临界区的互斥锁：避免并发创建/更新转发规则时，
     * 两个请求都在对方尚未提交端口占用记录前查到"端口空闲"，进而对同一物理端口
     * 各自向节点下发监听，导致 gost 侧出现 "address already in use"。
     */
    private final Object portAllocationLock = new Object();

    @Override
    public R createForward(ForwardDto forwardDto) {
        synchronized (portAllocationLock) {
            return createForwardConfig(forwardDto);
        }
    }

    private R createForwardConfig(ForwardDto forwardDto) {
        // 1. 获取当前用户信息
        UserInfo currentUser = getCurrentUserInfo();

        // 1.0 管理员可通过 userId 指定代哪个用户创建转发规则（用户管理页"管理转发规则"入口）；
        // 非管理员忽略该字段，规则归属始终是自己。管理员代用户创建时，规则的权限/额度校验按该用户
        // 自己的额度进行（与编辑他人转发时的既有规则一致），而不是套用管理员自身不受限的权限
        UserInfo effectiveUser = currentUser;
        if (currentUser.getRoleId() == ADMIN_ROLE_ID && forwardDto.getUserId() != null
                && !forwardDto.getUserId().equals(currentUser.getUserId())) {
            User targetUser = userService.getById(forwardDto.getUserId());
            if (targetUser == null) {
                return R.err("目标用户不存在");
            }
            effectiveUser = new UserInfo(targetUser.getId().intValue(), targetUser.getRoleId(), targetUser.getUser());
        }

        // 1.0.1 规则归属者没有套餐、流量用完或账号到期时不能创建规则；提前检查，避免先提示没有隧道权限
        User ruleOwner = userService.getById(effectiveUser.getUserId());
        String blockReason = effectiveUser.getRoleId() == ADMIN_ROLE_ID
                ? adminBlockReason(ruleOwner, System.currentTimeMillis())
                : currentRuleServiceBlockReason(ruleOwner);
        if (blockReason != null) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, blockReason);
        }

        // 1.1 校验隧道选择方式：显式隧道 或 入口/出口设备组，二选一（沿用发起请求者本人的身份校验，
        // 管理员可自由选择任意设备组，不受目标用户所在用户组限制）
        R modeCheck = validateDeviceGroupSelection(forwardDto.getTunnelId(), forwardDto.getInDeviceGroupId(),
                forwardDto.getOutDeviceGroupId(), currentUser);
        if (modeCheck.getCode() != 0) {
            return modeCheck;
        }

        // 2. 解析隧道（显式指定隧道时查真实记录；设备组模式在内存中拼出等效对象，不落库）
        Tunnel tunnel = tunnelResolver.resolveTunnel(forwardDto.getTunnelId(), forwardDto.getInDeviceGroupId(), forwardDto.getOutDeviceGroupId());
        if (tunnel == null) {
            return R.err("隧道不存在");
        }
        if (tunnel.getStatus() != TUNNEL_STATUS_ACTIVE) {
            return R.err("隧道已禁用，无法创建转发");
        }
        String groupError = forwardGroupError(currentUser, forwardDto.getGroupId(), null);
        if (groupError != null) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, groupError);
        }
        String targetBlocked = forwardTargetBlockReason(currentUser, forwardDto.getRemoteAddr(), tunnel);
        if (targetBlocked != null) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, targetBlocked);
        }

        // 3. 权限和限制检查（按规则归属者 effectiveUser 校验，管理员创建自己的规则时两者相同）
        UserTunnel userTunnel = tunnelResolver.resolveUserTunnel(effectiveUser.getUserId(), forwardDto.getTunnelId(), forwardDto.getInDeviceGroupId());
        if (userTunnel != null && !Objects.equals(userTunnel.getStatus(), 1)) {
            return R.err("隧道权限已禁用");
        }
        if (effectiveUser.getRoleId() != ADMIN_ROLE_ID && isTunnelGrantExpired(userTunnel, System.currentTimeMillis())) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, TUNNEL_GRANT_EXPIRED);
        }
        UserPermissionResult permissionResult = checkUserPermissions(effectiveUser, tunnel, userTunnel, null);
        if (permissionResult.isHasError()) {
            return R.err(permissionResult.getErrorMessage());
        }

        PortAllocation portAllocation = allocatePorts(tunnel, forwardDto.getInPort());
        if (portAllocation.isHasError()) {
            return R.err(portAllocation.getErrorMessage());
        }

        Forward forward = createForwardEntity(forwardDto, effectiveUser, portAllocation);
        forward.setBackupOutNodeIds(ExitFailover.join(tunnel.getBackupOutNodeIds()));
        // 链式出口按实际部署的节点、端口和协议做后续操作。
        forward.setChainHops(ChainExit.serialize(tunnel.getChainHops()));
        if (!this.save(forward)) {
            return R.err("端口转发创建失败");
        }

        // 6. 获取所需的节点信息
        NodeInfo nodeInfo = getRequiredNodes(tunnel);
        if (nodeInfo.isHasError()) {
            this.removeById(forward.getId());
            return R.err(nodeInfo.getErrorMessage());
        }

        // 7. 调用Gost服务创建转发
        R gostResult = createGostServices(forward, tunnel, permissionResult.getLimiter(), nodeInfo, permissionResult.getUserTunnel());

        if (gostResult.getCode() != 0) {
            if (isNodeOfflineFailure(gostResult)) {
                // 节点当前离线：规则本身正常保存，只是暂时无法把配置推送到节点，不应因此阻止创建。
                // 登记进同步重试队列，节点重新上线后会自动补推，无需再手动编辑保存。
                log.warn("转发 {} 创建成功，但目标节点当前离线，配置暂未同步：{}", forward.getId(), gostResult.getMsg());
                enqueueForwardSyncTask(forward, tunnel, gostResult.getMsg());
                return okWithMsg("转发规则已创建，但目标节点当前离线，已加入同步重试队列，节点上线后会自动补推配置");
            }
            this.removeById(forward.getId());
            return gostResult;
        }

        return R.ok();
    }

    /**
     * 判断 Gost 操作失败是否是因为目标节点当前离线/连接已断开（而非配置本身有问题）。
     */
    private boolean isNodeOfflineFailure(R gostResult) {
        if (gostResult == null || gostResult.getMsg() == null) return false;
        String msg = gostResult.getMsg();
        return msg.contains("不在线") || msg.contains("连接已断开");
    }

    /**
     * 构造一个 code=0、带自定义提示文案的成功响应（{@link R#ok(Object)} 是把参数存进 data 而非 msg，
     * 前端这里要读的是 msg，所以不能直接用它）
     */
    private R okWithMsg(String msg) {
        R result = R.ok();
        result.setMsg(msg);
        return result;
    }

    private static Set<Long> forwardingNodeIds(Tunnel tunnel) {
        Set<Long> nodeIds = new LinkedHashSet<>();
        if (tunnel.getInNodeId() != null) {
            nodeIds.add(tunnel.getInNodeId());
        }
        if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD && tunnel.getOutNodeId() != null) {
            nodeIds.addAll(ExitFailover.allOutNodeIds(tunnel));
        }
        // 链式出口：每一跳的节点都要就绪
        nodeIds.addAll(ChainExit.nodeIds(tunnel.getChainHops()));
        return nodeIds;
    }

    /**
     * 登记一条「转发同步」任务队列项：节点离线导致的 gost 配置推送失败时调用，
     * dedupKey 用转发ID，节点重新上线或定时兜底扫描时会自动重试推送
     */
    private void enqueueForwardSyncTask(Forward forward, Tunnel tunnel, String error) {
        enqueueForwardSyncTask(forward, tunnel, error, null);
    }

    private Long enqueueForwardSyncTask(Forward forward, Tunnel tunnel, String error, String reportedServiceName) {
        JSONObject payload = new JSONObject();
        payload.put("forwardId", forward.getId());
        payload.put("summary", "转发规则「" + forward.getName() + "」");
        if (reportedServiceName != null) {
            payload.put("reportedServiceName", reportedServiceName);
        }
        String key = String.valueOf(forward.getId());
        List<Long> nodeIds = tunnel == null ? Collections.emptyList() : new ArrayList<>(forwardingNodeIds(tunnel));
        // 新的目标状态用新的队列项，避免正在结束的旧任务把它标成成功。
        taskQueueService.removeByTypeAndKey("FORWARD_SYNC", key);
        return taskQueueService.enqueue("FORWARD_SYNC", key, payload.toJSONString(), nodeIds, error);
    }

    @Override
    public R getAllForwards() {
        UserInfo currentUser = getCurrentUserInfo();

        List<ForwardWithTunnelDto> forwardList;
        if (currentUser.getRoleId() != ADMIN_ROLE_ID) {
            forwardList = baseMapper.selectForwardsWithTunnelByUserId(currentUser.getUserId());
        } else {
            forwardList = baseMapper.selectAllForwardsWithTunnel();
        }

        return R.ok(forwardList);
    }

    @Override
    public R updateForward(ForwardUpdateDto forwardUpdateDto) {
        synchronized (portAllocationLock) {
            return updateForwardConfig(forwardUpdateDto);
        }
    }

    @Override
    public R syncForwardForTunnel(Long forwardId, Integer tunnelId, boolean configurationChanged) {
        return syncForwardOrQueue(forwardId, tunnelId, true, configurationChanged);
    }

    @Override
    public R syncRestoredForward(Long forwardId) {
        return syncForwardOrQueue(forwardId, null, false, true);
    }

    private R syncForwardOrQueue(Long forwardId, Integer tunnelId, boolean checkTunnel, boolean configurationChanged) {
        synchronized (portAllocationLock) {
            Forward forward = this.getById(forwardId);
            if (forward == null || (checkTunnel && !Objects.equals(forward.getTunnelId(), tunnelId))) {
                return R.ok();
            }
            String key = String.valueOf(forwardId);
            TaskQueue pending = taskQueueService.getOne(new QueryWrapper<TaskQueue>()
                    .eq("task_type", "FORWARD_SYNC").eq("dedup_key", key).eq("status", "PENDING"));
            if (!configurationChanged && pending == null) {
                return R.ok();
            }
            String reportedServiceName = pending == null || pending.getPayload() == null ? null
                    : JSONObject.parseObject(pending.getPayload()).getString("reportedServiceName");
            Tunnel tunnel = resolveTunnelForStatus(forward);
            R result;
            try {
                result = syncForwardConfig(forward, tunnel, reportedServiceName);
            } catch (RuntimeException e) {
                log.warn("同步转发 {} 失败", forwardId, e);
                result = R.err("下发转发配置失败：" + e.getMessage());
            }
            if (result.getCode() == 0) {
                taskQueueService.removeByTypeAndKey("FORWARD_SYNC", key);
            } else {
                enqueueForwardSyncTask(forward, tunnel, result.getMsg(), reportedServiceName);
            }
            return result;
        }
    }

    @Override
    public void syncForNodeAddressChange(Long nodeId, List<Long> tunnelIds) {
        List<Forward> candidates = this.list(new QueryWrapper<Forward>()
                .eq("status", FORWARD_STATUS_ACTIVE)
                .and(query -> query.isNotNull("out_device_group_id")
                        .or(!tunnelIds.isEmpty()).in(!tunnelIds.isEmpty(), "tunnel_id", tunnelIds)));
        Set<Long> groupIds = deviceGroupService.list(new QueryWrapper<DeviceGroup>().select("id").eq("node_id", nodeId))
                .stream().map(DeviceGroup::getId).collect(Collectors.toSet());

        for (Forward forward : candidates) {
            boolean affected;
            if (forward.getTunnelId() != null) {
                affected = tunnelIds.contains(forward.getTunnelId().longValue());
            } else {
                List<ChainExitHop> hops = ChainExit.parse(forward.getChainHops());
                affected = hops.isEmpty()
                        ? groupIds.contains(forward.getOutDeviceGroupId())
                                || ExitFailover.parse(forward.getBackupOutNodeIds()).contains(nodeId)
                        : ChainExit.nodeIds(hops).contains(nodeId);
            }
            if (affected) {
                Tunnel tunnel = resolveTunnelForStatus(forward);
                Long taskId = enqueueForwardSyncTask(forward, tunnel, null, null);
                if (taskId == null) {
                    throw new IllegalStateException("无法登记转发 " + forward.getId() + " 的节点地址同步任务");
                }
                taskQueueService.dispatch(taskId);
            }
        }
    }

    private R updateForwardConfig(ForwardUpdateDto forwardUpdateDto) {
        // 1. 获取当前用户信息
        UserInfo currentUser = getCurrentUserInfo();
        if (currentUser.getRoleId() != ADMIN_ROLE_ID) {
            User user = userService.getById(currentUser.getUserId());
            if (user == null) return R.err("用户不存在");
            if (user.getStatus() == 0) return R.err("用户已到期或被禁用");
            // 更新会下发配置，先确认当前账号可以使用转发服务。
            String blockReason = currentRuleServiceBlockReason(user);
            if (blockReason != null) {
                return R.err(RULE_SERVICE_BLOCKED_CODE, blockReason);
            }
        }

        // 1.1 校验隧道选择方式：显式隧道 或 入口/出口设备组，二选一
        R modeCheck = validateDeviceGroupSelection(forwardUpdateDto.getTunnelId(), forwardUpdateDto.getInDeviceGroupId(),
                forwardUpdateDto.getOutDeviceGroupId(), currentUser);
        if (modeCheck.getCode() != 0) {
            return modeCheck;
        }

        // 2. 检查转发是否存在
        Forward existForward = validateForwardExists(forwardUpdateDto.getId(), currentUser);
        if (existForward == null) {
            return R.err("转发不存在");
        }

        // 管理员编辑自己的规则检查额度，编辑其他账号的规则时检查所属账号能否运行。
        if (currentUser.getRoleId() == ADMIN_ROLE_ID
                && Objects.equals(currentUser.getUserId(), existForward.getUserId())) {
            String adminBlockReason = adminBlockReason(userService.getById(currentUser.getUserId()), System.currentTimeMillis());
            if (adminBlockReason != null) {
                return R.err(RULE_SERVICE_BLOCKED_CODE, adminBlockReason);
            }
        } else if (currentUser.getRoleId() == ADMIN_ROLE_ID && isOwnerInactive(existForward)) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, "规则所属用户已停用、到期或没有套餐");
        }

        // 3. 检查隧道是否存在和可用
        Tunnel tunnel = tunnelResolver.resolveTunnel(forwardUpdateDto.getTunnelId(), forwardUpdateDto.getInDeviceGroupId(), forwardUpdateDto.getOutDeviceGroupId());
        if (tunnel == null) {
            return R.err("隧道不存在");
        }
        if (tunnel.getStatus() != TUNNEL_STATUS_ACTIVE) {
            return R.err("隧道已禁用，无法更新转发");
        }
        String groupError = forwardGroupError(currentUser, forwardUpdateDto.getGroupId(), existForward.getGroupId());
        if (groupError != null) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, groupError);
        }
        String targetBlocked = forwardTargetBlockReason(currentUser, forwardUpdateDto.getRemoteAddr(), tunnel);
        if (targetBlocked != null) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, targetBlocked);
        }
        boolean tunnelChanged = isTunnelChanged(existForward, forwardUpdateDto);
        // 出口设备组的故障转移组变了（或规则创建后才给出口配了故障转移组）：备用出口节点与已部署的不一致，
        // 需要像换隧道一样重新分配出口端口并重建配置，旧备用出口上的服务才会被清理
        // 链式出口的路径（各跳的节点或协议）和已部署的不同，同样要重新分配端口并重建
        boolean backupsChanged = isBackupSetChanged(existForward, tunnel) || isChainPathChanged(existForward, tunnel);

        // 4. 解析新隧道选择对应的UserTunnel（即使隧道未变化也需要，用于权限检查和构建服务名称）
        UserTunnel userTunnel;
        if (currentUser.getRoleId() == ADMIN_ROLE_ID) {
            // 管理员用户通过forward记录获取原始的用户ID，用于构建正确的服务名称
            userTunnel = tunnelResolver.resolveUserTunnel(existForward.getUserId(), forwardUpdateDto.getTunnelId(), forwardUpdateDto.getInDeviceGroupId());
        } else {
            userTunnel = tunnelResolver.resolveUserTunnel(currentUser.getUserId(), forwardUpdateDto.getTunnelId(), forwardUpdateDto.getInDeviceGroupId());
        }

        if (currentUser.getRoleId() != ADMIN_ROLE_ID && isTunnelGrantExpired(userTunnel, System.currentTimeMillis())) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, TUNNEL_GRANT_EXPIRED);
        }
        if (userTunnel != null && !Objects.equals(userTunnel.getStatus(), 1)) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, "隧道权限已禁用");
        }

        // 5. 检查权限和限制
        UserPermissionResult permissionResult = null;
        if (tunnelChanged) {
            if (currentUser.getRoleId() == ADMIN_ROLE_ID) {
                // 管理员操作自己的转发时，不需要检查权限限制
                if (Objects.equals(currentUser.getUserId(), existForward.getUserId())) {
                    permissionResult = UserPermissionResult.success(null, null);
                } else {
                    // 管理员操作用户转发时，需要检查原用户是否有新隧道权限
                    // 获取原转发用户的信息
                    User originalUser = userService.getById(existForward.getUserId());
                    if (originalUser == null) {
                        return R.err("用户不存在");
                    }

                    // 检查原用户是否有新隧道权限
                    if (userTunnel == null) {
                        return R.err("用户没有该隧道权限");
                    }

                    if (userTunnel.getStatus() != 1) {
                        return R.err("隧道被禁用");
                    }

                    // 检查原用户的转发数量限制（账号级别，套餐决定的总量上限）
                    R quotaCheckResult = checkForwardQuota(existForward.getUserId(), originalUser, forwardUpdateDto.getId());
                    if (quotaCheckResult.getCode() != 0) {
                        return R.err("用户" + quotaCheckResult.getMsg());
                    }

                    permissionResult = UserPermissionResult.success(null, userTunnel);
                }
            } else {
                // 普通用户检查自己的权限
                permissionResult = checkUserPermissions(currentUser, tunnel, userTunnel, forwardUpdateDto.getId());
                if (permissionResult.isHasError()) {
                    return R.err(permissionResult.getErrorMessage());
                }
            }
        }

        if (currentUser.getRoleId() != ADMIN_ROLE_ID && userTunnel == null) {
            return R.err("你没有该隧道权限");
        }

        // 6. 更新Forward对象
        Forward updatedForward = updateForwardEntity(forwardUpdateDto, existForward, tunnel, backupsChanged);

        // 7. 获取所需的节点信息
        NodeInfo nodeInfo = getRequiredNodes(tunnel);
        if (nodeInfo.isHasError()) {
            return R.err(nodeInfo.getErrorMessage());
        }

        // 8. 调用Gost服务更新转发
        R gostResult;
        boolean topologyChanged = tunnelChanged || backupsChanged;
        if (topologyChanged) {
            // 隧道变化时：先删除原配置，再创建新配置
            gostResult = updateGostServicesWithTunnelChange(existForward, updatedForward, tunnel, permissionResult != null ? permissionResult.getLimiter() : null, nodeInfo, userTunnel);
        } else {
            // 隧道未变化时：直接更新配置
            gostResult = updateGostServices(updatedForward, tunnel, permissionResult != null ? permissionResult.getLimiter() : null, nodeInfo, userTunnel);
        }

        String serviceName = buildServiceName(updatedForward.getId(), updatedForward.getUserId(), userTunnel);
        return saveUpdatedForward(updatedForward, existForward, tunnel, topologyChanged, serviceName, gostResult);
    }

    /**
     * 配置推送后保存规则。编辑不改变运行状态：已暂停的规则保存后仍然暂停，否则修改规则或隧道会让
     * 流量用完、账号到期和用户自己暂停的规则恢复运行；其余规则保存后为运行中。
     */
    R saveUpdatedForward(Forward updatedForward, Forward existForward, Tunnel tunnel, boolean topologyChanged, String serviceName, R gostResult) {
        boolean wasPaused = Objects.equals(existForward.getStatus(), FORWARD_STATUS_PAUSED);
        int statusAfterSave = wasPaused ? FORWARD_STATUS_PAUSED : FORWARD_STATUS_ACTIVE;

        if (gostResult.getCode() != 0) {
            if (topologyChanged) {
                return gostResult;
            }
            if (isNodeOfflineFailure(gostResult)) {
                // 节点当前离线：更新内容正常保存，只是暂时无法把配置推送到节点，不应因此阻止保存。
                log.warn("转发 {} 更新成功，但目标节点当前离线，配置暂未同步：{}", updatedForward.getId(), gostResult.getMsg());
                updatedForward.setStatus(statusAfterSave);
                boolean savedOffline = persistForwardEdit(updatedForward, existForward);
                if (savedOffline) {
                    enqueueForwardSyncTask(updatedForward, tunnel, gostResult.getMsg());
                }
                return savedOffline
                        ? okWithMsg("端口转发已更新，但目标节点当前离线，已加入同步重试队列，节点上线后会自动补推配置")
                        : R.err("端口转发更新失败");
            }
            return wasPaused ? keepPausedAfterPush(updatedForward, tunnel, serviceName, gostResult) : gostResult;
        }

        updatedForward.setStatus(statusAfterSave);
        if (wasPaused) {
            R pauseResult = keepPausedAfterPush(updatedForward, tunnel, serviceName, gostResult);
            if (pauseResult.getCode() != 0) {
                // 配置已经推送成功，修改要保存；服务可能已经启动，交给队列重新推送并暂停
                log.warn("转发 {} 更新后重新暂停失败：{}", updatedForward.getId(), pauseResult.getMsg());
                boolean savedPaused = persistForwardEdit(updatedForward, existForward);
                if (savedPaused) {
                    enqueueForwardSyncTask(updatedForward, tunnel, pauseResult.getMsg());
                }
                return savedPaused
                        ? okWithMsg("端口转发已更新，但暂停服务未成功（节点可能离线），已加入同步重试队列")
                        : R.err("端口转发更新失败");
            }
        }
        boolean result = persistForwardEdit(updatedForward, existForward);
        if (result) {
            taskQueueService.removeByTypeAndKey("FORWARD_SYNC", String.valueOf(updatedForward.getId()));
        }
        return result ? R.ok("端口转发更新成功") : R.err("端口转发更新失败");
    }

    private boolean persistForwardEdit(Forward updatedForward, Forward existForward) {
        if (updatedForward.getGroupId() == null && existForward.getGroupId() != null) {
            return this.update(updatedForward, new UpdateWrapper<Forward>()
                    .eq("id", updatedForward.getId()).set("group_id", null));
        }
        return this.updateById(updatedForward);
    }

    @Override
    public R deleteForward(Long id) {
        // 1. 获取当前用户信息
        UserInfo currentUser = getCurrentUserInfo();

        // 2. 检查转发是否存在
        Forward forward = validateForwardExists(id, currentUser);
        if (forward == null) {
            return R.err("端口转发不存在");
        }

        // 3. 获取隧道信息
        Tunnel tunnel = tunnelResolver.resolveTunnel(forward);
        if (tunnel == null) {
            return R.err("隧道不存在");
        }

        // 4. 权限检查（仅普通用户需要）
        UserTunnel userTunnel = null;
        if (currentUser.getRoleId() != ADMIN_ROLE_ID) {
            userTunnel = tunnelResolver.resolveUserTunnel(currentUser.getUserId(), forward);
            if (userTunnel == null) {
                return R.err("你没有该隧道权限");
            }
        } else {
            // 管理员删除用户记录时，需要获取对应的UserTunnel用于构建正确的服务名称
            userTunnel = tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
        }

        // 5. 获取所需的节点信息
        NodeInfo nodeInfo = getRequiredNodes(tunnel);
        if (nodeInfo.isHasError()) {
            return R.err(nodeInfo.getErrorMessage());
        }

        // 6. 调用Gost服务删除转发
        R gostResult = deleteGostServices(forward, tunnel, nodeInfo, userTunnel);
        if (gostResult.getCode() != 0) {
            return gostResult;
        }

        // 7. 删除转发记录
        boolean result = this.removeById(id);
        if (result) {
            taskQueueService.removeByTypeAndKey("FORWARD_SYNC", String.valueOf(id));
            return R.ok("端口转发删除成功");
        } else {
            return R.err("端口转发删除失败");
        }
    }

    @Override
    public R deleteForwardsForGrant(UserTunnel grant) {
        return deleteDeployedForwards(new QueryWrapper<Forward>()
                .eq("user_id", grant.getUserId()).eq("tunnel_id", grant.getTunnelId()), grant);
    }

    @Override
    public R deleteForwardsForUser(Long userId) {
        return deleteDeployedForwards(new QueryWrapper<Forward>().eq("user_id", userId), null);
    }

    private R deleteDeployedForwards(QueryWrapper<Forward> query, UserTunnel grantOverride) {
        synchronized (portAllocationLock) {
            String error = null;
            for (Forward forward : this.list(query)) {
                Tunnel tunnel = tunnelResolver.resolveTunnel(forward);
                UserTunnel grant = grantOverride != null ? grantOverride : tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
                R result = tunnel == null ? R.err("隧道不存在") : deleteDeployedServices(forward, tunnel, grant);
                if (result.getCode() != 0) {
                    // 保留暂停的规则，等待节点重新连接或管理员重试删除。
                    applyForwardPause(forward, tunnel, grant, null);
                    error = result.getMsg();
                } else if (!this.removeById(forward.getId())) {
                    applyForwardPause(forward, tunnel, grant, null);
                    error = "转发记录删除失败";
                } else {
                    taskQueueService.removeByTypeAndKey("FORWARD_SYNC", String.valueOf(forward.getId()));
                }
            }
            return error == null ? R.ok() : R.err(error);
        }
    }

    @Override
    public R pauseForward(Long id) {
        synchronized (portAllocationLock) {
            return changeForwardStatus(id, false);
        }
    }

    @Override
    public R resumeForward(Long id) {
        synchronized (portAllocationLock) {
            return changeForwardStatus(id, true);
        }
    }

    @Override
    public R forceDeleteForward(Long id) {
        // 1. 获取当前用户信息
        UserInfo currentUser = getCurrentUserInfo();

        // 2. 检查转发是否存在且用户有权限操作
        Forward forward = validateForwardExists(id, currentUser);
        if (forward == null) {
            return R.err("端口转发不存在");
        }

        // 3. 直接删除转发记录，跳过GOST服务删除
        boolean result = this.removeById(id);
        if (result) {
            taskQueueService.removeByTypeAndKey("FORWARD_SYNC", String.valueOf(id));
            return R.ok("端口转发强制删除成功");
        } else {
            return R.err("端口转发强制删除失败");
        }
    }

    @Override
    @Transactional
    public R clearForwardFlow(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return R.err("请选择要清空流量的规则");
        }
        UserInfo currentUser = getCurrentUserInfo();
        Set<Long> unique = new LinkedHashSet<>(ids);
        List<Forward> selected = this.list(new QueryWrapper<Forward>()
                .select("id", "in_flow", "out_flow").in("id", unique)
                .eq(currentUser.getRoleId() != ADMIN_ROLE_ID, "user_id", currentUser.getUserId())
                .orderByAsc("id").last("FOR UPDATE"));
        if (selected.size() != unique.size()) {
            return R.err("转发规则不存在或无权限操作");
        }
        List<Long> toReset = selected.stream()
                .filter(forward -> !Objects.equals(forward.getInFlow(), 0L) || !Objects.equals(forward.getOutFlow(), 0L))
                .map(Forward::getId).collect(Collectors.toList());
        if (toReset.isEmpty()) {
            return R.ok();
        }
        int updated = baseMapper.update(null, new UpdateWrapper<Forward>().in("id", toReset)
                .set("in_flow", 0L)
                .set("out_flow", 0L));
        if (updated != toReset.size()) {
            throw new IllegalStateException("规则流量重置失败");
        }
        return R.ok();
    }

    private R changeForwardStatus(Long id, boolean resume) {
        UserInfo currentUser = getCurrentUserInfo();
        boolean admin = currentUser.getRoleId() == ADMIN_ROLE_ID;
        if (!admin) {
            User user = userService.getById(currentUser.getUserId());
            if (user == null) return R.err("用户不存在");
            if (Objects.equals(user.getStatus(), 0)) return R.err("用户已到期或被禁用");
        }

        Forward forward = validateForwardExists(id, currentUser);
        if (forward == null) {
            return R.err("转发不存在");
        }
        Tunnel tunnel = resolveTunnelForStatus(forward);
        if (tunnel == null) {
            return R.err("隧道不存在");
        }

        UserTunnel userTunnel = tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
        if (!admin && userTunnel == null) {
            return R.err("你没有该隧道权限");
        }
        if (!resume) {
            return applyForwardPause(forward, tunnel, userTunnel, null);
        }

        if (tunnel.getStatus() != TUNNEL_STATUS_ACTIVE) {
            return R.err("隧道已禁用，无法恢复服务");
        }
        if (userTunnel != null && !Objects.equals(userTunnel.getStatus(), 1)) {
            return R.err("隧道权限已禁用");
        }
        if (isLegacyGrantMissing(forward, userTunnel)) {
            return R.err("规则所属用户没有隧道权限");
        }
        if (isTunnelGrantExpired(userTunnel, System.currentTimeMillis())) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, TUNNEL_GRANT_EXPIRED);
        }
        if (admin && Objects.equals(currentUser.getUserId(), forward.getUserId())) {
            String reason = adminBlockReason(userService.getById(currentUser.getUserId()), System.currentTimeMillis());
            if (reason != null) {
                return R.err(RULE_SERVICE_BLOCKED_CODE, reason);
            }
        } else if (!admin) {
            String reason = currentRuleServiceBlockReason(userService.getById(currentUser.getUserId()));
            if (reason != null) {
                return R.err(RULE_SERVICE_BLOCKED_CODE, reason);
            }
        } else if (isOwnerInactive(forward)) {
            return R.err(RULE_SERVICE_BLOCKED_CODE, "规则所属用户已停用、到期或没有套餐");
        }

        // 按当前配置恢复，避免节点直接启动暂停前的旧套餐限速。
        NodeInfo nodeInfo = getRequiredNodes(tunnel);
        R result = nodeInfo.isHasError()
                ? R.err(nodeInfo.getErrorMessage())
                : updateGostServices(forward, tunnel, null, nodeInfo, userTunnel, false);
        if (result.getCode() != 0) {
            return saveStatusPendingSync(forward, tunnel, FORWARD_STATUS_ACTIVE, result.getMsg());
        }
        return saveSyncedStatus(forward, FORWARD_STATUS_ACTIVE);
    }

    @Override
    public R pauseForwardForPolicy(Long id, String reportedServiceName) {
        synchronized (portAllocationLock) {
            Forward forward = this.getById(id);
            if (forward == null) {
                return R.ok();
            }
            Tunnel tunnel = resolveTunnelForStatus(forward);
            UserTunnel userTunnel = tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
            return applyForwardPause(forward, tunnel, userTunnel, reportedServiceName);
        }
    }

    private Tunnel resolveTunnelForStatus(Forward forward) {
        Tunnel tunnel = tunnelResolver.resolveTunnel(forward);
        return tunnel == null ? unassignedDeviceTunnel(forward) : tunnel;
    }

    private boolean isOwnerInactive(Forward forward) {
        User owner = userService.getById(forward.getUserId());
        return owner != null && (Objects.equals(owner.getStatus(), 0)
                || (!Objects.equals(owner.getRoleId(), ADMIN_ROLE_ID)
                    && (owner.getPackageId() == null || packagePlanService.getById(owner.getPackageId()) == null
                        || (owner.getExpTime() != null && owner.getExpTime() <= System.currentTimeMillis()))));
    }

    private boolean isGrantInactive(Forward forward, UserTunnel grant) {
        return isLegacyGrantMissing(forward, grant)
                || (grant != null && (!Objects.equals(grant.getStatus(), 1)
                    || (forward.getTunnelId() != null && isTunnelGrantExpired(grant, System.currentTimeMillis()))));
    }

    private boolean isLegacyGrantMissing(Forward forward, UserTunnel grant) {
        if (grant != null || forward.getTunnelId() == null) {
            return false;
        }
        User owner = userService.getById(forward.getUserId());
        return owner != null && !Objects.equals(owner.getRoleId(), ADMIN_ROLE_ID);
    }

    private R applyForwardPause(Forward forward, Tunnel tunnel, UserTunnel userTunnel, String reportedServiceName) {
        R result = pauseDeployedServices(forward, tunnel, userTunnel, reportedServiceName);
        if (result.getCode() != 0) {
            return saveStatusPendingSync(forward, tunnel, FORWARD_STATUS_PAUSED, result.getMsg(), reportedServiceName);
        }
        return saveSyncedStatus(forward, FORWARD_STATUS_PAUSED);
    }

    private R pauseDeployedServices(Forward forward, Tunnel tunnel, UserTunnel userTunnel, String reportedServiceName) {
        if (tunnel == null) {
            return R.err("隧道不存在");
        }
        String name = buildServiceName(forward.getId(), forward.getUserId(), userTunnel);
        R result = pauseOnNodes(tunnel, name);
        if (reportedServiceName != null && !reportedServiceName.equals(name)
                && reportedServiceName.startsWith(forward.getId() + "_" + forward.getUserId() + "_")) {
            R reportedResult = pauseOnNodes(tunnel, reportedServiceName);
            if (reportedResult.getCode() != 0) {
                return reportedResult;
            }
        }
        return result;
    }

    private R saveSyncedStatus(Forward forward, int targetStatus) {
        if (!updateForwardStatus(forward.getId(), targetStatus)) {
            return R.err("更新状态失败");
        }
        taskQueueService.removeByTypeAndKey("FORWARD_SYNC", String.valueOf(forward.getId()));
        return R.ok(targetStatus == FORWARD_STATUS_PAUSED ? "服务已暂停" : "服务已恢复");
    }

    @Override
    public R diagnoseForward(Long id) {
        // 1. 获取当前用户信息
        UserInfo currentUser = getCurrentUserInfo();

        // 2. 检查转发是否存在且用户有权限访问
        Forward forward = validateForwardExists(id, currentUser);
        if (forward == null) {
            return R.err("转发不存在");
        }

        // 2.1 规则被暂停/异常时，转发本身没在运行，诊断没有意义，拒绝执行
        // （前端按钮已经据此禁用，这里是防止绕过前端直接调接口）
        if (forward.getStatus() == null || forward.getStatus() != FORWARD_STATUS_ACTIVE) {
            return R.err("转发规则未处于正常状态，暂不能诊断");
        }

        // 3. 获取隧道信息
        Tunnel tunnel = tunnelResolver.resolveTunnel(forward);
        if (tunnel == null) {
            return R.err("隧道不存在");
        }

        // 4. 获取入口节点信息
        Node inNode = nodeService.getNodeById(tunnel.getInNodeId());
        if (inNode == null) {
            return R.err("入口节点不存在");
        }

        // 5. 按隧道类型生成要诊断的目标，按「站点设置·诊断连接次数」逐个执行
        List<TcpPingDiagnosisUtil.Probe> probes;
        try {
            probes = buildDiagnosisProbes(forward, tunnel, inNode);
        } catch (IllegalArgumentException e) {
            return R.err(e.getMessage());
        }
        List<TcpPingDiagnosisResult> results = new ArrayList<>();
        for (TcpPingDiagnosisUtil.Probe probe : probes) {
            results.add(TcpPingDiagnosisUtil.run(probe));
        }

        // 7. 构建诊断报告
        // 面板反馈按连接尝试统计：入口端反馈与出口端反馈的连接明细合计
        Map<String, Object> dispatchStats = TcpPingDiagnosisUtil.buildDispatchStats(results);

        Map<String, Object> diagnosisReport = new HashMap<>();
        diagnosisReport.put("forwardId", id);
        diagnosisReport.put("forwardName", forward.getName());
        diagnosisReport.put("tunnelType", tunnel.getType() == TUNNEL_TYPE_PORT_FORWARD ? "端口转发" : "隧道转发");
        diagnosisReport.put("results", results);
        diagnosisReport.put("dispatchStats", dispatchStats);
        diagnosisReport.put("timestamp", System.currentTimeMillis());

        return R.ok(diagnosisReport);
    }

    /**
     * 诊断详情：用户点开某一段的详细结果时，只对这一段重新测试，连接次数使用「站点设置·诊断详情连接次数」，
     * 与首次诊断的次数分开。目标必须是该转发规则本来要诊断的那几个（段类型 + 地址 + 端口），防止借此让节点测任意地址
     */
    @Override
    public R diagnoseForwardDetail(Long id, String leg, String targetIp, Integer targetPort) {
        UserInfo currentUser = getCurrentUserInfo();
        Forward forward = validateForwardExists(id, currentUser);
        if (forward == null) {
            return R.err("转发不存在");
        }
        if (forward.getStatus() == null || forward.getStatus() != FORWARD_STATUS_ACTIVE) {
            return R.err("转发规则未处于正常状态，暂不能诊断");
        }
        Tunnel tunnel = tunnelResolver.resolveTunnel(forward);
        if (tunnel == null) {
            return R.err("隧道不存在");
        }
        Node inNode = nodeService.getNodeById(tunnel.getInNodeId());
        if (inNode == null) {
            return R.err("入口节点不存在");
        }
        List<TcpPingDiagnosisUtil.Probe> probes;
        try {
            probes = buildDiagnosisProbes(forward, tunnel, inNode);
        } catch (IllegalArgumentException e) {
            return R.err(e.getMessage());
        }
        TcpPingDiagnosisUtil.Probe probe = TcpPingDiagnosisUtil.findProbe(probes, leg, targetIp, targetPort);
        if (probe == null) {
            return R.err("诊断目标不属于该转发规则");
        }
        return R.ok(TcpPingDiagnosisUtil.run(probe, TcpPingDiagnosisUtil.getDetailPingCount()));
    }

    /**
     * 生成转发规则要诊断的目标：端口转发是入口节点直接测目标地址；隧道转发是入口测出口、出口测目标地址。
     * 地址无法解析、出口节点不存在时抛 IllegalArgumentException，消息即返回给前端的原因
     */
    private List<TcpPingDiagnosisUtil.Probe> buildDiagnosisProbes(Forward forward, Tunnel tunnel, Node inNode) {
        List<TcpPingDiagnosisUtil.Probe> probes = new ArrayList<>();
        String[] remoteAddresses = forward.getRemoteAddr().split(",");
        if (tunnel.getType() == TUNNEL_TYPE_PORT_FORWARD) {
            // 端口转发：入口节点直接TCP ping目标地址
            for (String remoteAddress : remoteAddresses) {
                String targetIp = extractIpFromAddress(remoteAddress);
                int targetPort = extractPortFromAddress(remoteAddress);
                if (targetIp == null || targetPort == -1) {
                    throw new IllegalArgumentException("无法解析目标地址: " + remoteAddress);
                }
                probes.add(new TcpPingDiagnosisUtil.Probe(inNode, targetIp, targetPort, "转发->目标", "inbound", forward.getInDeviceGroupId()));
            }
        } else if (ChainExit.isChain(tunnel)) {
            addChainDiagnosisProbes(probes, forward, tunnel, inNode, remoteAddresses);
        } else {
            // 隧道转发：入口TCP ping出口，出口TCP ping目标
            Node outNode = nodeService.getNodeById(tunnel.getOutNodeId());
            if (outNode == null) {
                throw new IllegalArgumentException("出口节点不存在");
            }
            // 入口TCP ping出口（使用转发的出口端口）
            probes.add(new TcpPingDiagnosisUtil.Probe(inNode, outNode.getServerIp(), forward.getOutPort(), "入口->出口", "inbound", forward.getInDeviceGroupId()));
            for (String remoteAddress : remoteAddresses) {
                String targetIp = extractIpFromAddress(remoteAddress);
                int targetPort = extractPortFromAddress(remoteAddress);
                if (targetIp == null || targetPort == -1) {
                    throw new IllegalArgumentException("无法解析目标地址: " + remoteAddress);
                }
                probes.add(new TcpPingDiagnosisUtil.Probe(outNode, targetIp, targetPort, "出口->目标", "outbound", forward.getOutDeviceGroupId()));
            }
            // 故障转移：备用出口也要能被入口连上、能连上目标，否则主出口故障时切过去也不通
            List<Long> backupIds = tunnel.getBackupOutNodeIds() == null ? Collections.<Long>emptyList() : tunnel.getBackupOutNodeIds();
            for (int i = 0; i < backupIds.size(); i++) {
                Node backupNode = nodeService.getNodeById(backupIds.get(i));
                if (backupNode == null) {
                    continue;
                }
                String label = "备用出口" + (i + 1);
                probes.add(new TcpPingDiagnosisUtil.Probe(inNode, backupNode.getServerIp(), forward.getOutPort(), "入口->" + label, "inbound", forward.getInDeviceGroupId()));
                for (String remoteAddress : remoteAddresses) {
                    String targetIp = extractIpFromAddress(remoteAddress);
                    int targetPort = extractPortFromAddress(remoteAddress);
                    if (targetIp == null || targetPort == -1) {
                        throw new IllegalArgumentException("无法解析目标地址: " + remoteAddress);
                    }
                    probes.add(new TcpPingDiagnosisUtil.Probe(backupNode, targetIp, targetPort, label + "->目标", "outbound", null));
                }
            }
        }
        return probes;
    }

    /**
     * 链式出口：入口测第 1 跳，每一跳测下一跳（用下一跳的中继端口），最后一跳测目标地址。
     * 入口那一段归入口诊断，其余归出口诊断，显示各跳自己的设备组
     */
    private void addChainDiagnosisProbes(List<TcpPingDiagnosisUtil.Probe> probes, Forward forward, Tunnel tunnel, Node inNode, String[] remoteAddresses) {
        List<ChainExitHop> hops = tunnel.getChainHops();
        List<Node> hopNodes = new ArrayList<>();
        for (int i = 0; i < hops.size(); i++) {
            Node node = nodeService.getNodeById(hops.get(i).getNodeId());
            if (node == null) {
                throw new IllegalArgumentException("链式出口第 " + (i + 1) + " 跳的节点不存在");
            }
            hopNodes.add(node);
        }
        probes.add(new TcpPingDiagnosisUtil.Probe(inNode, hopNodes.get(0).getServerIp(), hops.get(0).getPort(), "入口->第1跳", "inbound", forward.getInDeviceGroupId()));
        for (int i = 0; i + 1 < hops.size(); i++) {
            probes.add(new TcpPingDiagnosisUtil.Probe(hopNodes.get(i), hopNodes.get(i + 1).getServerIp(), hops.get(i + 1).getPort(),
                    "第" + (i + 1) + "跳->第" + (i + 2) + "跳", "outbound", hops.get(i).getGroupId()));
        }
        int last = hops.size() - 1;
        for (String remoteAddress : remoteAddresses) {
            String targetIp = extractIpFromAddress(remoteAddress);
            int targetPort = extractPortFromAddress(remoteAddress);
            if (targetIp == null || targetPort == -1) {
                throw new IllegalArgumentException("无法解析目标地址: " + remoteAddress);
            }
            probes.add(new TcpPingDiagnosisUtil.Probe(hopNodes.get(last), targetIp, targetPort, "第" + (last + 1) + "跳->目标", "outbound", hops.get(last).getGroupId()));
        }
    }

    @Override
    public R updateForwardOrder(Map<String, Object> params) {
        try {
            // 1. 获取当前用户信息
            UserInfo currentUser = getCurrentUserInfo();

            // 2. 验证参数
            if (!params.containsKey("forwards")) {
                return R.err("缺少forwards参数");
            }

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> forwardsList = (List<Map<String, Object>>) params.get("forwards");
            if (forwardsList == null || forwardsList.isEmpty()) {
                return R.err("forwards参数不能为空");
            }

            // 3. 验证用户权限（只能更新自己的转发）
            if (currentUser.getRoleId() != ADMIN_ROLE_ID) {
                // 普通用户只能更新自己的转发
                List<Long> forwardIds = forwardsList.stream()
                        .map(item -> Long.valueOf(item.get("id").toString()))
                        .distinct()
                        .collect(Collectors.toList());

                // 检查所有转发是否属于当前用户
                QueryWrapper<Forward> queryWrapper = new QueryWrapper<>();
                queryWrapper.in("id", forwardIds);
                queryWrapper.eq("user_id", currentUser.getUserId());

                long count = this.count(queryWrapper);
                if (count != forwardIds.size()) {
                    return R.err("只能更新自己的转发排序");
                }
            }

            // 4. 逐条只更新排序值：不能用只带 id / inx 的实体做 updateById，
            //    入口 / 出口设备组、备用出口、链式出口路径这些字段是 IGNORED 更新策略，会被一起写成空
            Map<Long, Integer> orders = new LinkedHashMap<>();
            for (Map<String, Object> forwardData : forwardsList) {
                orders.put(Long.valueOf(forwardData.get("id").toString()), Integer.valueOf(forwardData.get("inx").toString()));
            }
            for (Map.Entry<Long, Integer> order : orders.entrySet()) {
                this.update(null, new UpdateWrapper<Forward>().eq("id", order.getKey()).set("inx", order.getValue()));
            }
            log.info("用户 {} 更新了 {} 个转发的排序", currentUser.getUserName(), orders.size());
            return R.ok("排序更新成功");

        } catch (Exception e) {
            log.error("更新转发排序失败", e);
            return R.err("更新排序时发生错误: " + e.getMessage());
        }
    }

    /**
     * 从地址字符串中提取IP地址
     * 支持格式: ip:port, [ipv6]:port, domain:port
     */
    private String extractIpFromAddress(String address) {
        if (address == null || address.trim().isEmpty()) {
            return null;
        }

        address = address.trim();

        // IPv6格式: [ipv6]:port
        if (address.startsWith("[")) {
            int closeBracket = address.indexOf(']');
            if (closeBracket > 1) {
                return address.substring(1, closeBracket);
            }
        }

        // IPv4或域名格式: ip:port 或 domain:port
        int lastColon = address.lastIndexOf(':');
        if (lastColon > 0) {
            return address.substring(0, lastColon);
        }

        // 如果没有端口，直接返回地址
        return address;
    }

    /**
     * 从地址字符串中提取端口号
     * 支持格式: ip:port, [ipv6]:port, domain:port
     */
    private int extractPortFromAddress(String address) {
        if (address == null || address.trim().isEmpty()) {
            return -1;
        }

        address = address.trim();

        // IPv6格式: [ipv6]:port
        if (address.startsWith("[")) {
            int closeBracket = address.indexOf(']');
            if (closeBracket > 1 && closeBracket + 1 < address.length() && address.charAt(closeBracket + 1) == ':') {
                String portStr = address.substring(closeBracket + 2);
                try {
                    return Integer.parseInt(portStr);
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }

        // IPv4或域名格式: ip:port 或 domain:port
        int lastColon = address.lastIndexOf(':');
        if (lastColon > 0 && lastColon + 1 < address.length()) {
            String portStr = address.substring(lastColon + 1);
            try {
                return Integer.parseInt(portStr);
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        // 如果没有端口，返回-1表示无法解析
        return -1;
    }


    /**
     * 获取当前用户信息
     */
    private UserInfo getCurrentUserInfo() {
        Integer userId = JwtUtil.getUserIdFromToken();
        Integer roleId = JwtUtil.getRoleIdFromToken();
        String userName = JwtUtil.getNameFromToken();
        return new UserInfo(userId, roleId, userName);
    }

    /**
     * 验证转发是否存在且用户有权限访问
     */
    private Forward validateForwardExists(Long forwardId, UserInfo currentUser) {
        Forward forward = this.getById(forwardId);
        if (forward == null) {
            return null;
        }

        // 普通用户只能操作自己的转发
        if (currentUser.getRoleId() != ADMIN_ROLE_ID &&
                !Objects.equals(currentUser.getUserId(), forward.getUserId())) {
            return null;
        }

        return forward;
    }

    /**
     * 获取所需的节点信息
     */
    private NodeInfo getRequiredNodes(Tunnel tunnel) {
        // 设备组没有绑定设备时节点 ID 为空，直接按节点不存在处理
        Node inNode = tunnel.getInNodeId() == null ? null : nodeService.getNodeById(tunnel.getInNodeId());
        if (inNode == null) {
            return NodeInfo.error("入口节点不存在");
        }

        Node outNode = null;
        if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            outNode = tunnel.getOutNodeId() == null ? null : nodeService.getNodeById(tunnel.getOutNodeId());
            if (outNode == null) {
                return NodeInfo.error("出口节点不存在");
            }
        }

        return NodeInfo.success(inNode, outNode);
    }

    /**
     * 校验隧道选择方式：显式隧道 或 入口/出口设备组，二选一；设备组模式下校验设备组存在性与可见性。
     * 不创建/复用任何 Tunnel/UserTunnel 记录——设备组模式转发始终以 {@link TunnelResolver}
     * 在内存中拼出的等效对象驱动，不在此处落库。
     */
    private R validateDeviceGroupSelection(Integer explicitTunnelId, Long inDeviceGroupId, Long outDeviceGroupId,
                                            UserInfo currentUser) {
        if (explicitTunnelId != null) {
            return R.ok();
        }
        if (inDeviceGroupId == null) {
            return R.err("请指定隧道或入口设备组");
        }

        DeviceGroup inGroup = deviceGroupService.getById(inDeviceGroupId);
        if (inGroup == null) {
            return R.err("入口设备组不存在");
        }

        DeviceGroup outGroup = null;
        if (outDeviceGroupId != null) {
            outGroup = deviceGroupService.getById(outDeviceGroupId);
            if (outGroup == null) {
                return R.err("出口设备组不存在");
            }
        }

        String typeError = deviceGroupTypeError(inGroup, outGroup);
        if (typeError != null) {
            return R.err(typeError);
        }

        // 链式出口的每一跳都要能用（设备组还在、是出口、绑定了有连接地址的设备）
        if (outGroup != null && "chain".equals(outGroup.getDirection())) {
            String chainError = tunnelResolver.chainExitError(outGroup);
            if (chainError != null) {
                return R.err(chainError);
            }
        }

        String directError = directForwardError(inGroup, outGroup);
        if (directError != null) {
            return R.err(directError);
        }

        String allowedOutError = allowedOutGroupError(inGroup, outGroup);
        if (allowedOutError != null) {
            return R.err(allowedOutError);
        }

        String allowedInError = allowedInGroupError(inGroup, outGroup);
        if (allowedInError != null) {
            return R.err(allowedInError);
        }

        if (currentUser.getRoleId() != ADMIN_ROLE_ID) {
            R visibilityCheck = checkDeviceGroupVisibility(inGroup, currentUser.getUserId());
            if (visibilityCheck.getCode() != 0) {
                return visibilityCheck;
            }
            if (outGroup != null) {
                visibilityCheck = checkDeviceGroupVisibility(outGroup, currentUser.getUserId());
                if (visibilityCheck.getCode() != 0) {
                    return visibilityCheck;
                }
            }
        }

        return R.ok();
    }

    /**
     * 设备组类型决定了节点的用途：仅监控的节点不转发流量（可能没有地址），入口和出口也不能互换。
     * 出口可以是出口、入口＋出口或链式出口。前端只列出匹配的设备组，这里防止绕过前端。没有类型的旧数据按入口处理。
     */
    static String deviceGroupTypeError(DeviceGroup inGroup, DeviceGroup outGroup) {
        String inDirection = inGroup.getDirection() == null ? "inbound" : inGroup.getDirection();
        if (!"inbound".equals(inDirection) && !"both".equals(inDirection)) {
            return "设备组「" + inGroup.getName() + "」不能作为入口使用";
        }
        if (outGroup != null && !"outbound".equals(outGroup.getDirection()) && !"both".equals(outGroup.getDirection())
                && !"chain".equals(outGroup.getDirection())) {
            return "设备组「" + outGroup.getName() + "」不能作为出口使用";
        }
        return null;
    }

    /**
     * 入口设备组的直接转发策略：0-禁止（必须选择出口），1-可选，2-强制（不能选择出口）；
     * 没有配置（旧数据）按可选处理。
     */
    static String directForwardError(DeviceGroup inGroup, DeviceGroup outGroup) {
        Integer mode = inGroup.getDirectForwardMode();
        if (mode == null) {
            return null;
        }
        if (mode == 0 && outGroup == null) {
            return "入口设备组「" + inGroup.getName() + "」不允许直接转发，请选择出口设备组";
        }
        if (mode == 2 && outGroup != null) {
            return "入口设备组「" + inGroup.getName() + "」只能直接转发，不能选择出口设备组";
        }
        return null;
    }

    /**
     * 入口设备组设置了限制出口时，出口只能在允许列表内选择；列表为空表示不限制。
     * 前端已按同样规则过滤出口选项，这里防止绕过前端。
     */
    static String allowedOutGroupError(DeviceGroup inGroup, DeviceGroup outGroup) {
        if (outGroup == null) {
            return null;
        }
        String allowed = inGroup.getAllowedOutGroupIds();
        if (allowed == null || allowed.trim().isEmpty()) {
            return null;
        }
        for (String part : allowed.split(",")) {
            if (part.trim().equals(String.valueOf(outGroup.getId()))) {
                return null;
            }
        }
        return "入口设备组「" + inGroup.getName() + "」不允许使用出口设备组「" + outGroup.getName() + "」";
    }

    /**
     * 出口设备组设置了限制入口时，入口只能在允许列表内选择；列表为空表示不限制。
     */
    static String allowedInGroupError(DeviceGroup inGroup, DeviceGroup outGroup) {
        if (outGroup == null) {
            return null;
        }
        String allowed = outGroup.getAllowedInGroupIds();
        if (allowed == null || allowed.trim().isEmpty()) {
            return null;
        }
        for (String part : allowed.split(",")) {
            if (part.trim().equals(String.valueOf(inGroup.getId()))) {
                return null;
            }
        }
        return "出口设备组「" + outGroup.getName() + "」不允许使用入口设备组「" + inGroup.getName() + "」";
    }

    /**
     * 校验普通用户是否有权限使用该设备组：
     * 单端隧道用户自建设备组（ownerUserId 非空）——只有拥有者本人可用；
     * 管理员建立的设备组——未绑定用户组则所有人可用，否则需与自身用户组一致
     */
    private R checkDeviceGroupVisibility(DeviceGroup group, Integer userId) {
        if (group.getOwnerUserId() != null && group.getOwnerUserId().equals(userId.longValue())) {
            return R.ok();
        }
        // 对所有用户隐藏的设备组不会出现在普通用户的列表里，知道 ID 也不能用
        if (Integer.valueOf(HIDE_FROM_ALL_USERS).equals(group.getHideInProbe())) {
            return R.err("无权限使用设备组：" + group.getName());
        }
        if (group.getOwnerUserId() != null) {
            return R.err("无权限使用设备组：" + group.getName());
        }
        List<Long> allowedUserGroupIds = deviceGroupService.getUserGroupIds(group.getId());
        User user = userService.getById(userId);
        if (!allowedUserGroupIds.isEmpty()
                && (user == null || user.getGroupId() == null || !allowedUserGroupIds.contains(user.getGroupId()))) {
            return R.err("无权限使用设备组：" + group.getName());
        }
        // 用户组设置了可用节点组时，设备组的节点（链式出口是每一跳的节点）必须在这些节点组里
        if (!nodeGroupScope.groupAllowed(group, nodeGroupScope.allowedNodeGroups(user))) {
            return R.err("无权限使用设备组：" + group.getName());
        }
        return R.ok();
    }

    /**
     * 检查用户权限和限制
     */
    private UserPermissionResult checkUserPermissions(UserInfo currentUser, Tunnel tunnel, UserTunnel userTunnel, Long excludeForwardId) {
        if (currentUser.getRoleId() == ADMIN_ROLE_ID) {
            return UserPermissionResult.success(null, null);
        }

        // 获取用户信息（流量/到期时间/转发数量等额度统一由账号自身的套餐控制，
        // 不再额外维护一套隧道级别的额度——避免账号层与隧道层两套限制重复配置、互相打架）
        // 账号到期、无套餐、流量用完已由 ruleServiceBlockReason 在创建和更新入口拦截
        User userInfo = userService.getById(currentUser.getUserId());

        // 检查用户隧道权限
        if (userTunnel == null) {
            return UserPermissionResult.error("你没有该隧道权限");
        }

        if (userTunnel.getStatus() != 1) {
            return UserPermissionResult.error("隧道被禁用");
        }

        // 转发数量限制检查
        R quotaCheckResult = checkForwardQuota(currentUser.getUserId(), userInfo, excludeForwardId);
        if (quotaCheckResult.getCode() != 0) {
            return UserPermissionResult.error(quotaCheckResult.getMsg());
        }

        return UserPermissionResult.success(null, userTunnel);
    }

    /** 普通用户只能把规则放进自己的分组；分组没变时不检查，不影响编辑已有规则 */
    String forwardGroupError(UserInfo currentUser, Long groupId, Long currentGroupId) {
        if (currentUser.getRoleId() == ADMIN_ROLE_ID || groupId == null || groupId <= 0 || groupId.equals(currentGroupId)) {
            return null;
        }
        ForwardGroup group = forwardGroupService.getById(groupId);
        return group != null && Objects.equals(group.getUserId(), currentUser.getUserId()) ? null : "分组不存在";
    }

    /**
     * 普通用户的转发目标限制，见 {@link ForwardTargetPolicy}。管理员不受限；用户自己的节点也不受限，
     * 在自建节点上转发到本机服务是单端隧道的正常用法。真正去连目标的是隧道转发的出口节点、端口转发的入口节点。
     */
    /** 实际连接目标地址的节点：端口转发是入口，隧道转发是出口，链式出口是最后一跳 */
    static Long targetDialNodeId(Tunnel tunnel) {
        if (ChainExit.isChain(tunnel)) {
            return tunnel.getChainHops().get(tunnel.getChainHops().size() - 1).getNodeId();
        }
        return tunnel.getType() != null && tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD && tunnel.getOutNodeId() != null
                ? tunnel.getOutNodeId() : tunnel.getInNodeId();
    }

    private String forwardTargetBlockReason(UserInfo currentUser, String remoteAddr, Tunnel tunnel) {
        if (currentUser.getRoleId() == ADMIN_ROLE_ID) {
            return null;
        }
        Long dialNodeId = targetDialNodeId(tunnel);
        long ownedGroups = deviceGroupService.count(new QueryWrapper<DeviceGroup>()
                .eq("node_id", dialNodeId).eq("owner_user_id", currentUser.getUserId()));
        if (ownedGroups > 0) {
            return null;
        }
        ViteConfig allowPrivate = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", ForwardTargetPolicy.CONFIG_ALLOW_PRIVATE));
        Node dialNode = nodeService.getNodeById(dialNodeId);
        List<String> nodeAddrs = dialNode == null ? Collections.emptyList() : Arrays.asList(dialNode.getServerIp(), dialNode.getIp());
        return ForwardTargetPolicy.checkRemoteAddrs(remoteAddr,
                allowPrivate != null && "true".equals(allowPrivate.getValue()), nodeAddrs, InetAddress::getAllByName);
    }

    /**
     * 规则归属者当前能否使用转发服务，不能时返回原因，能用时返回 null。
     * 没有套餐就不能使用，管理员在用户管理里手动设置的流量和规则数不算套餐。
     */
    static String ruleServiceBlockReason(User user, long now) {
        if (user == null) {
            return "用户不存在";
        }
        // 放在到期判断前面：新注册用户的到期时间就是注册时刻，没买过套餐不该提示「已到期」
        if (user.getPackageId() == null) {
            return "用户未购买套餐";
        }
        if (user.getExpTime() != null && user.getExpTime() <= now) {
            return "当前账号已到期";
        }
        if (Integer.valueOf(0).equals(user.getStatus())) {
            return "用户已被禁用";
        }
        return isFlowExhausted(user) ? "用户流量已用完" : null;
    }

    private String currentRuleServiceBlockReason(User user) {
        String reason = ruleServiceBlockReason(user, System.currentTimeMillis());
        if (reason == null && packagePlanService.getById(user.getPackageId()) == null) {
            return "用户套餐已不存在";
        }
        return reason;
    }

    /** 管理员受到期和流量限制，但不要求套餐：默认的管理员账号没有套餐，要求套餐的话新装的面板连规则都建不了 */
    static String adminBlockReason(User user, long now) {
        if (user == null) {
            return "用户不存在";
        }
        if (user.getExpTime() != null && user.getExpTime() <= now) {
            return "当前账号已到期";
        }
        return isFlowExhausted(user) ? "用户流量已用完" : null;
    }

    /** 隧道授权有自己的到期时间；状态要等每天 0 点的任务才改，所以到期当天只看状态拦不住 */
    static boolean isTunnelGrantExpired(UserTunnel userTunnel, long now) {
        return userTunnel != null && userTunnel.getExpTime() != null && userTunnel.getExpTime() <= now;
    }

    private static boolean isFlowExhausted(User user) {
        long flowLimit = user.getFlow() == null ? 0L : user.getFlow();
        long used = (user.getInFlow() == null ? 0L : user.getInFlow()) + (user.getOutFlow() == null ? 0L : user.getOutFlow());
        return flowLimit <= 0 || used >= flowLimit * BYTES_TO_GB;
    }

    /**
     * 检查用户转发数量限制（账号级别，套餐决定的总量上限）
     */
    private R checkForwardQuota(Integer userId, User userInfo, Long excludeForwardId) {
        QueryWrapper<Forward> userQuery = new QueryWrapper<Forward>().eq("user_id", userId);
        if (excludeForwardId != null) {
            userQuery.ne("id", excludeForwardId);
        }
        long userForwardCount = this.count(userQuery);
        if (userForwardCount >= userInfo.getNum()) {
            return R.err("用户总转发数量已达上限，当前限制：" + userInfo.getNum() + "个");
        }

        return R.ok();
    }

    /**
     * 分配端口
     */
    private PortAllocation allocatePorts(Tunnel tunnel, Integer specifiedInPort) {
        return allocatePorts(tunnel, specifiedInPort, null);
    }

    /**
     * 分配端口
     */
    private PortAllocation allocatePorts(Tunnel tunnel, Integer specifiedInPort, Long excludeForwardId) {
        Integer inPort;

        if (specifiedInPort != null) {
            // 用户指定了入口端口，需要检查是否可用
            if (!isInPortAvailable(tunnel, specifiedInPort, excludeForwardId)) {
                return PortAllocation.error("指定的入口端口 " + specifiedInPort + " 已被占用或不在允许范围内");
            }
            inPort = specifiedInPort;
        } else {
            // 用户未指定端口时自动分配
            inPort = allocateInPort(tunnel, excludeForwardId);
            if (inPort == null) {
                return PortAllocation.error("隧道入口端口已满，无法分配新端口");
            }
        }

        Integer outPort = null;
        if (ChainExit.isChain(tunnel)) {
            // 链式出口：每一跳在各自节点上分配中继端口，第 1 跳的端口即出口端口
            String chainError = allocateChainHopPorts(tunnel, inPort, excludeForwardId);
            if (chainError != null) {
                return PortAllocation.error(chainError);
            }
            outPort = tunnel.getChainHops().get(0).getPort();
        } else if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            outPort = allocateOutPort(tunnel, excludeForwardId);
            if (outPort == null) {
                return PortAllocation.error("隧道出口端口已满，无法分配新端口");
            }
        }

        return PortAllocation.success(inPort, outPort);
    }

    /**
     * 给链式出口的每一跳分配端口，直接写进隧道里的各跳。同一个节点在这条规则里出现多次（入口也是某一跳、
     * 两跳用同一个节点）时端口互不相同。分配失败返回原因
     */
    private String allocateChainHopPorts(Tunnel tunnel, Integer inPort, Long excludeForwardId) {
        return assignChainHopPorts(tunnel.getChainHops(), tunnel.getInNodeId(), inPort,
                nodeService::getNodeById, nodeId -> getAllUsedPortsOnNode(nodeId, excludeForwardId));
    }

    static String assignChainHopPorts(List<ChainExitHop> hops, Long inNodeId, Integer inPort,
                                      java.util.function.Function<Long, Node> nodes,
                                      java.util.function.Function<Long, Set<Integer>> usedPortsOnNode) {
        Map<Long, Set<Integer>> takenByThisRule = new HashMap<>();
        if (inNodeId != null && inPort != null) {
            takenByThisRule.computeIfAbsent(inNodeId, k -> new HashSet<>()).add(inPort);
        }
        for (int i = 0; i < hops.size(); i++) {
            ChainExitHop hop = hops.get(i);
            Node node = nodes.apply(hop.getNodeId());
            if (node == null) {
                return "链式出口第 " + (i + 1) + " 跳的节点不存在";
            }
            Set<Integer> used = new HashSet<>(usedPortsOnNode.apply(hop.getNodeId()));
            used.addAll(takenByThisRule.getOrDefault(hop.getNodeId(), Collections.emptySet()));
            Integer port = firstFreePort(node.getPortSta(), node.getPortEnd(), used);
            if (port == null) {
                return "链式出口第 " + (i + 1) + " 跳的端口已满，无法分配新端口";
            }
            hop.setPort(port);
            takenByThisRule.computeIfAbsent(hop.getNodeId(), k -> new HashSet<>()).add(port);
        }
        return null;
    }

    /**
     * 创建Forward实体对象
     */
    private Forward createForwardEntity(ForwardDto forwardDto, UserInfo currentUser, PortAllocation portAllocation) {
        Forward forward = new Forward();
        // 先复制DTO的属性，再设置其他属性，避免被覆盖
        BeanUtils.copyProperties(forwardDto, forward);
        forward.setStatus(FORWARD_STATUS_ACTIVE);
        forward.setInPort(portAllocation.getInPort());
        forward.setOutPort(portAllocation.getOutPort());
        forward.setUserId(currentUser.getUserId());
        forward.setUserName(currentUser.getUserName());
        forward.setCreatedTime(System.currentTimeMillis());
        forward.setUpdatedTime(System.currentTimeMillis());
        return forward;
    }

    /**
     * 更新Forward实体对象
     */
    private Forward updateForwardEntity(ForwardUpdateDto forwardUpdateDto, Forward existForward, Tunnel tunnel, boolean backupsChanged) {
        Forward forward = new Forward();
        BeanUtils.copyProperties(forwardUpdateDto, forward);
        if (!forwardUpdateDto.isGroupIdSpecified()) {
            forward.setGroupId(existForward.getGroupId());
        }
        // 归属不能由请求决定：否则普通用户改掉 userId 就能把规则转给别人，流量也计到对方账上
        forward.setUserId(existForward.getUserId());

        // 处理端口分配逻辑
        boolean tunnelChanged = isTunnelSelectionChanged(existForward.getTunnelId(), existForward.getInDeviceGroupId(), existForward.getOutDeviceGroupId(),
                forwardUpdateDto.getTunnelId(), forwardUpdateDto.getInDeviceGroupId(), forwardUpdateDto.getOutDeviceGroupId());
        boolean inPortChanged = forwardUpdateDto.getInPort() != null &&
                !Objects.equals(forwardUpdateDto.getInPort(), existForward.getInPort());

        if (tunnelChanged || backupsChanged || inPortChanged) {
            // 隧道变化、备用出口变化或入口端口变化时需要重新分配
            Integer specifiedInPort = forwardUpdateDto.getInPort();
            // 如果没有指定新端口但隧道未变化，保持原端口
            if (specifiedInPort == null && !tunnelChanged) {
                specifiedInPort = existForward.getInPort();
            }

            PortAllocation portAllocation = allocatePorts(tunnel, specifiedInPort, forwardUpdateDto.getId());
            if (portAllocation.isHasError()) {
                throw new RuntimeException(portAllocation.getErrorMessage());
            }
            forward.setInPort(portAllocation.getInPort());
            forward.setOutPort(portAllocation.getOutPort());
        } else {
            // 隧道和端口都未变化，保持原端口
            forward.setInPort(existForward.getInPort());
            forward.setOutPort(existForward.getOutPort());
            // 链式出口的路径没变（变了会走上面重新分配），各跳沿用已部署的端口
            keepDeployedChainPorts(tunnel, existForward);
        }

        forward.setBackupOutNodeIds(ExitFailover.join(tunnel.getBackupOutNodeIds()));
        forward.setChainHops(ChainExit.serialize(tunnel.getChainHops()));
        forward.setUpdatedTime(System.currentTimeMillis());
        return forward;
    }

    /** 把规则上记录的各跳端口填进按当前配置解析出的链式出口路径（调用前已确认两者各跳的节点和协议相同） */
    static void keepDeployedChainPorts(Tunnel tunnel, Forward existForward) {
        if (!ChainExit.isChain(tunnel)) {
            return;
        }
        List<ChainExitHop> deployed = ChainExit.parse(existForward.getChainHops());
        List<ChainExitHop> hops = tunnel.getChainHops();
        if (deployed.size() != hops.size()) {
            throw new RuntimeException("链式出口的路径与已部署的不一致，请重新保存");
        }
        for (int i = 0; i < hops.size(); i++) {
            hops.get(i).setPort(deployed.get(i).getPort());
        }
    }

    /**
     * 设备组模式下，按当前链式出口配置解析出的路径（各跳的节点和协议），与规则上记录的已部署路径是否不同；
     * 不是链式出口的规则两边都为空，返回 false
     */
    static boolean isChainPathChanged(Forward existForward, Tunnel tunnel) {
        if (existForward.getTunnelId() != null || tunnel.getId() != null) {
            return false;
        }
        return !ChainExit.topologyKey(ChainExit.parse(existForward.getChainHops())).equals(ChainExit.topologyKey(tunnel.getChainHops()));
    }

    /**
     * 设备组模式下，按当前出口设备组配置解析出的备用出口节点，与规则上记录的已部署备用出口是否不同
     */
    private boolean isBackupSetChanged(Forward existForward, Tunnel tunnel) {
        if (existForward.getTunnelId() != null || tunnel.getId() != null) {
            return false;
        }
        return !Objects.equals(
                ExitFailover.join(ExitFailover.parse(existForward.getBackupOutNodeIds())),
                ExitFailover.join(tunnel.getBackupOutNodeIds()));
    }

    /**
     * 创建Gost服务
     */
    private R createGostServices(Forward forward, Tunnel tunnel, Integer limiter, NodeInfo nodeInfo, UserTunnel userTunnel) {
        String serviceName = buildServiceName(forward.getId(), forward.getUserId(), userTunnel);

        // 隧道转发需要创建链和远程服务
        if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            R chainResult = createChainService(nodeInfo.getInNode(), serviceName, ExitFailover.allOutIps(tunnel), forward.getOutPort(), tunnel.getProtocol(), tunnel.getInterfaceName());
            if (chainResult.getCode() != 0) {
                GostUtil.DeleteChains(nodeInfo.getInNode().getId(), serviceName);
                return chainResult;
            }

            if (ChainExit.isChain(tunnel)) {
                // 链式出口：每一跳部署中继服务（中间跳带通往下一跳的链），任何一跳失败都整体回滚
                R hopResult = pushChainHops(serviceName, forward, tunnel, false);
                if (hopResult.getCode() != 0) {
                    GostUtil.DeleteChains(nodeInfo.getInNode().getId(), serviceName);
                    deleteRemoteOnAllOutNodes(tunnel, serviceName);
                    return hopResult;
                }
            } else {
                // 主出口和每个备用出口都部署同一个远端服务（同一个出口端口），任何一个失败都整体回滚
                for (Long outNodeId : ExitFailover.allOutNodeIds(tunnel)) {
                    Node outNode = Objects.equals(outNodeId, nodeInfo.getOutNode().getId()) ? nodeInfo.getOutNode() : nodeService.getNodeById(outNodeId);
                    R remoteResult = outNode == null
                            ? R.err("备用出口节点不存在")
                            : createRemoteService(outNode, serviceName, forward, tunnel.getProtocol(), forward.getInterfaceName());
                    if (remoteResult.getCode() != 0) {
                        GostUtil.DeleteChains(nodeInfo.getInNode().getId(), serviceName);
                        deleteRemoteOnAllOutNodes(tunnel, serviceName);
                        return remoteResult;
                    }
                }
            }
        }

        String interfaceName = null;
        // 创建主服务
        if (tunnel.getType() != TUNNEL_TYPE_TUNNEL_FORWARD) { // 不是隧道转发服务才会存在网络接口
            interfaceName = forward.getInterfaceName();
        }


        R serviceResult = createMainService(nodeInfo.getInNode(), serviceName, forward, limiter, tunnel.getType(), tunnel, forward.getStrategy(), interfaceName);
        if (serviceResult.getCode() != 0) {
            GostUtil.DeleteChains(nodeInfo.getInNode().getId(), serviceName);
            if (nodeInfo.getOutNode() != null) {
                deleteRemoteOnAllOutNodes(tunnel, serviceName);
            }
            return serviceResult;
        }
        return R.ok();
    }

    /** 删除主出口和全部备用出口上的远端服务（尽力而为，不存在或节点离线都忽略，由节点上线后的孤立配置清理兜底） */
    private void deleteRemoteOnAllOutNodes(Tunnel tunnel, String serviceName) {
        for (Long outNodeId : ExitFailover.allOutNodeIds(tunnel)) {
            GostUtil.DeleteRemoteService(outNodeId, serviceName);
        }
        deleteChainHopsAfterFirst(tunnel, serviceName);
    }

    /**
     * 链式出口第 2 跳起的中继服务（节点 ID → 服务名前缀，服务名再加 _tls）。第 1 跳的服务名与普通出口相同，
     * 由出口那部分逻辑处理；不是链式出口时为空
     */
    static List<Map.Entry<Long, String>> chainHopServicesAfterFirst(Tunnel tunnel, String serviceName) {
        List<Map.Entry<Long, String>> result = new ArrayList<>();
        if (!ChainExit.isChain(tunnel)) {
            return result;
        }
        List<ChainExitHop> hops = tunnel.getChainHops();
        for (int i = 1; i < hops.size(); i++) {
            result.add(new AbstractMap.SimpleEntry<>(hops.get(i).getNodeId(), ChainExit.hopServiceBase(serviceName, i)));
        }
        return result;
    }

    /**
     * 删除链式出口除第 1 跳服务以外的配置：各中间跳通往下一跳的链、第 2 跳起的中继服务。
     * 尽力而为（节点离线、已不存在都忽略），残留的由节点上线后的孤立配置清理删除
     */
    private String deleteChainHopsAfterFirst(Tunnel tunnel, String serviceName) {
        if (!ChainExit.isChain(tunnel)) {
            return null;
        }
        String error = null;
        List<ChainExitHop> hops = tunnel.getChainHops();
        for (int i = 0; i < hops.size(); i++) {
            ChainExitHop hop = hops.get(i);
            if (i > 0) {
                String message = gostDeleteError(GostUtil.DeleteRemoteService(hop.getNodeId(), ChainExit.hopServiceBase(serviceName, i)));
                if (message != null) {
                    log.info("删除链式出口第 {} 跳（节点 {}）的中继服务失败: {}", i + 1, hop.getNodeId(), message);
                    if (error == null) error = message;
                }
            }
            if (i < hops.size() - 1) {
                String message = gostDeleteError(GostUtil.DeleteChains(hop.getNodeId(), ChainExit.hopChainBase(serviceName, i)));
                if (message != null) {
                    log.info("删除链式出口第 {} 跳（节点 {}）通往下一跳的链失败: {}", i + 1, hop.getNodeId(), message);
                    if (error == null) error = message;
                }
            }
        }
        return error;
    }

    /**
     * 把链式出口的每一跳推送到节点：从最后一跳往前推，每一跳先建通往下一跳的链再建中继服务，
     * 这样上一跳开始转发时下一跳已经在监听。update 为 true 时先更新，节点上没有再新建。任何一跳失败立即返回
     */
    R pushChainHops(String serviceName, Forward forward, Tunnel tunnel, boolean update) {
        List<ChainExitHop> hops = tunnel.getChainHops();
        for (int i = hops.size() - 1; i >= 0; i--) {
            ChainExitHop hop = hops.get(i);
            String hopLabel = "链式出口第 " + (i + 1) + " 跳：";
            ChainExit.HopChain chain = ChainExit.hopChain(serviceName, i, hops);
            if (chain != null) {
                if (chain.nextAddress == null) {
                    return R.err("链式出口第 " + (i + 2) + " 跳的节点不存在");
                }
                GostDto chainResult = pushHopChain(hop.getNodeId(), chain, update);
                if (!isGostOperationSuccess(chainResult)) {
                    return R.err(hopLabel + chainResult.getMsg());
                }
            }
            ChainExit.HopService spec = ChainExit.hopService(serviceName, i, hops, forward.getRemoteAddr(), forward.getStrategy(), forward.getWeights(), forward.getInterfaceName());
            GostDto serviceResult = pushHopService(hop.getNodeId(), spec, update);
            if (!isGostOperationSuccess(serviceResult)) {
                return R.err(hopLabel + serviceResult.getMsg());
            }
        }
        return R.ok();
    }

    /** 在一跳的节点上新建 / 更新通往下一跳的链；更新时节点上没有就新建 */
    GostDto pushHopChain(Long nodeId, ChainExit.HopChain chain, boolean update) {
        List<String> addrs = Collections.singletonList(chain.nextAddress);
        GostDto result = update
                ? GostUtil.UpdateChains(nodeId, chain.base, addrs, chain.protocol, null)
                : GostUtil.AddChains(nodeId, chain.base, addrs, chain.protocol, null);
        if (update && result.getMsg() != null && result.getMsg().contains(GOST_NOT_FOUND_MSG)) {
            result = GostUtil.AddChains(nodeId, chain.base, addrs, chain.protocol, null);
        }
        return result;
    }

    /** 在一跳的节点上新建 / 更新中继服务；更新时节点上没有就新建 */
    GostDto pushHopService(Long nodeId, ChainExit.HopService spec, boolean update) {
        GostDto result = update
                ? GostUtil.UpdateRemoteService(nodeId, spec.base, spec.port, spec.remoteAddr, spec.protocol, spec.strategy, spec.weights, spec.interfaceName, spec.chain)
                : GostUtil.AddRemoteService(nodeId, spec.base, spec.port, spec.remoteAddr, spec.protocol, spec.strategy, spec.weights, spec.interfaceName, spec.chain);
        if (update && result.getMsg() != null && result.getMsg().contains(GOST_NOT_FOUND_MSG)) {
            result = GostUtil.AddRemoteService(nodeId, spec.base, spec.port, spec.remoteAddr, spec.protocol, spec.strategy, spec.weights, spec.interfaceName, spec.chain);
        }
        return result;
    }

    /**
     * 更新Gost服务
     */
    private R updateGostServices(Forward forward, Tunnel tunnel, Integer limiter, NodeInfo nodeInfo, UserTunnel userTunnel) {
        return updateGostServices(forward, tunnel, limiter, nodeInfo, userTunnel, true);
    }

    private R updateGostServices(Forward forward, Tunnel tunnel, Integer limiter, NodeInfo nodeInfo, UserTunnel userTunnel, boolean recordFailure) {
        String serviceName = buildServiceName(forward.getId(), forward.getUserId(), userTunnel);

        // 隧道转发需要更新链和远程服务
        if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            R chainResult = updateChainService(nodeInfo.getInNode(), serviceName, ExitFailover.allOutIps(tunnel), forward.getOutPort(), tunnel.getProtocol(), tunnel.getInterfaceName());
            if (chainResult.getCode() != 0) {
                if (recordFailure) updateForwardStatusToError(forward);
                return chainResult;
            }

            if (ChainExit.isChain(tunnel)) {
                R hopResult = pushChainHops(serviceName, forward, tunnel, true);
                if (hopResult.getCode() != 0) {
                    if (recordFailure) updateForwardStatusToError(forward);
                    return hopResult;
                }
            } else {
                for (Long outNodeId : ExitFailover.allOutNodeIds(tunnel)) {
                    Node outNode = Objects.equals(outNodeId, nodeInfo.getOutNode().getId()) ? nodeInfo.getOutNode() : nodeService.getNodeById(outNodeId);
                    R remoteResult = outNode == null
                            ? R.err("备用出口节点不存在")
                            : updateRemoteService(outNode, serviceName, forward, tunnel.getProtocol(), forward.getInterfaceName());
                    if (remoteResult.getCode() != 0) {
                        if (recordFailure) updateForwardStatusToError(forward);
                        return remoteResult;
                    }
                }
            }
        }
        String interfaceName = null;
        // 创建主服务
        if (tunnel.getType() != TUNNEL_TYPE_TUNNEL_FORWARD) { // 不是隧道转发服务才会存在网络接口
            interfaceName = forward.getInterfaceName();
        }
        // 更新主服务
        R serviceResult = updateMainService(nodeInfo.getInNode(), serviceName, forward, limiter, tunnel.getType(), tunnel, forward.getStrategy(), interfaceName);
        if (serviceResult.getCode() != 0) {
            if (recordFailure) updateForwardStatusToError(forward);
            return serviceResult;
        }

        return R.ok();
    }

    /**
     * 隧道变化时更新Gost服务：先删除原配置，再创建新配置
     */
    private R updateGostServicesWithTunnelChange(Forward existForward, Forward updatedForward, Tunnel newTunnel, Integer limiter, NodeInfo nodeInfo, UserTunnel userTunnel) {
        Tunnel oldTunnel = tunnelResolver.resolveTunnel(existForward);
        if (oldTunnel == null) {
            return R.err("原隧道不存在，无法删除旧配置");
        }
        Set<Long> nodeIds = forwardingNodeIds(oldTunnel);
        nodeIds.addAll(forwardingNodeIds(newTunnel));
        for (Long nodeId : nodeIds) {
            if (!WebSocketServer.hasOpenNodeSession(nodeId)) {
                return R.err("节点 " + nodeId + " 不在线，请等相关节点上线后再切换转发路径");
            }
        }

        R result = deleteDeployedServices(existForward, oldTunnel, tunnelResolver.resolveUserTunnel(existForward.getUserId(), existForward));
        if (result.getCode() == 0) {
            result = createGostServices(updatedForward, newTunnel, limiter, nodeInfo, userTunnel);
        }
        if (result.getCode() != 0) {
            // 切换中途失败时，数据库仍保留原路径。重试任务按原路径重新下发，恢复可能已删除的服务。
            enqueueForwardSyncTask(existForward, oldTunnel, result.getMsg());
            return R.err("切换转发路径失败，已登记恢复原配置：" + result.getMsg());
        }
        return R.ok();
    }

    private R deleteDeployedServices(Forward forward, Tunnel oldTunnel, UserTunnel oldUserTunnel) {
        String serviceName = buildServiceName(forward.getId(), forward.getUserId(), oldUserTunnel);
        Long inNodeId = oldTunnel.getInNodeId();
        if (inNodeId == null) {
            return R.err("原入口节点不存在");
        }

        String error = gostDeleteError(GostUtil.DeleteService(inNodeId, serviceName));
        if (error != null) return R.err(error);
        if (resolveCLimiterId(forward) != null) {
            GostUtil.DeleteCLimiters(inNodeId, forward.getId());
        }
        GostUtil.DeleteLimiters(inNodeId, "fwd_" + forward.getId());

        if (oldTunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            error = gostDeleteError(GostUtil.DeleteChains(inNodeId, serviceName));
            if (error != null) return R.err(error);
            for (Long outNodeId : ExitFailover.allOutNodeIds(oldTunnel)) {
                error = gostDeleteError(GostUtil.DeleteRemoteService(outNodeId, serviceName));
                if (error != null) return R.err(error);
            }
            error = deleteChainHopsAfterFirst(oldTunnel, serviceName);
            if (error != null) return R.err(error);
        }
        return R.ok();
    }

    private String gostDeleteError(GostDto result) {
        String message = result == null ? null : result.getMsg();
        if (Objects.equals(message, GOST_SUCCESS_MSG)
                || (message != null && message.contains(GOST_NOT_FOUND_MSG))) {
            return null;
        }
        return message == null ? "节点未返回删除结果" : message;
    }

    /**
     * 删除Gost服务
     */
    private R deleteGostServices(Forward forward, Tunnel tunnel, NodeInfo nodeInfo, UserTunnel userTunnel) {
        String serviceName = buildServiceName(forward.getId(), forward.getUserId(), userTunnel);

        // 删除主服务
        GostDto serviceResult = GostUtil.DeleteService(nodeInfo.getInNode().getId(), serviceName);
        if (!isGostOperationSuccess(serviceResult)) {
            return R.err(serviceResult.getMsg());
        }

        // 清理连接数/IP限制器（如果存在，忽略不存在的错误）
        if (resolveCLimiterId(forward) != null) {
            GostUtil.DeleteCLimiters(nodeInfo.getInNode().getId(), forward.getId());
        }

        // 清理规则限速派生出的限速器（如果存在，忽略不存在的错误）
        GostUtil.DeleteLimiters(nodeInfo.getInNode().getId(), "fwd_" + forward.getId());

        // 隧道转发需要删除链和远程服务
        if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            GostDto chainResult = GostUtil.DeleteChains(nodeInfo.getInNode().getId(), serviceName);
            if (!isGostOperationSuccess(chainResult)) {
                return R.err(chainResult.getMsg());
            }

            if (nodeInfo.getOutNode() != null) {
                GostDto remoteResult = GostUtil.DeleteRemoteService(nodeInfo.getOutNode().getId(), serviceName);
                if (!isGostOperationSuccess(remoteResult)) {
                    return R.err(remoteResult.getMsg());
                }
            }
            // 备用出口上的远端服务尽力清理：备用节点离线或服务已不存在不影响删除规则，
            // 节点重新上线后孤立配置清理会把残留的服务删掉
            for (Long backupId : tunnel.getBackupOutNodeIds() == null ? Collections.<Long>emptyList() : tunnel.getBackupOutNodeIds()) {
                GostDto backupResult = GostUtil.DeleteRemoteService(backupId, serviceName);
                if (!isGostOperationSuccess(backupResult)) {
                    log.info("删除备用出口 {} 上的远程服务失败: {}", backupId, backupResult.getMsg());
                }
            }
            // 链式出口的中间跳和后面各跳同样尽力清理
            deleteChainHopsAfterFirst(tunnel, serviceName);
        }

        return R.ok();
    }

    /**
     * 创建链服务
     */
    private R createChainService(Node inNode, String serviceName, List<String> outIps, Integer outPort, String protocol, String interfaceName) {
        GostDto result = GostUtil.AddChains(inNode.getId(), serviceName, buildOutAddrs(outIps, outPort), protocol, interfaceName);
        return isGostOperationSuccess(result) ? R.ok() : R.err(result.getMsg());
    }

    /** 出口地址加上出口端口；IPv6 地址要加方括号。主出口在前，备用出口按优先级在后 */
    static List<String> buildOutAddrs(List<String> outIps, Integer outPort) {
        List<String> addrs = new ArrayList<>();
        for (String outIp : outIps) {
            addrs.add(outIp.contains(":") ? "[" + outIp + "]:" + outPort : outIp + ":" + outPort);
        }
        return addrs;
    }

    /**
     * 创建远程服务
     */
    private R createRemoteService(Node outNode, String serviceName, Forward forward, String protocol, String interfaceName) {
        GostDto result = GostUtil.AddRemoteService(outNode.getId(), serviceName, forward.getOutPort(), forward.getRemoteAddr(), protocol, forward.getStrategy(), forward.getWeights(), interfaceName);
        return isGostOperationSuccess(result) ? R.ok() : R.err(result.getMsg());
    }

    /**
     * 创建主服务
     */
    private R createMainService(Node inNode, String serviceName, Forward forward, Integer limiter, Integer tunnelType, Tunnel tunnel, String strategy, String interfaceName) {
        Long climiter = resolveCLimiterId(forward);
        if (climiter != null) {
            GostDto climiterResult = GostUtil.AddCLimiters(inNode.getId(), climiter, forward.getConnLimit(), forward.getIpLimit());
            if (!isGostOperationSuccess(climiterResult)) {
                return R.err(climiterResult.getMsg());
            }
        }
        R limiterResult = updateEffectiveLimiter(inNode, forward, limiter);
        if (limiterResult.getCode() != 0) {
            return limiterResult;
        }
        String effectiveLimiter = (String) limiterResult.getData();
        GostDto result = GostUtil.AddService(inNode.getId(), serviceName, forward.getInPort(), effectiveLimiter, forward.getRemoteAddr(), tunnelType, tunnel, strategy, forward.getWeights(), interfaceName, climiter, forward.getAcceptProxyProtocol(), forward.getSendProxyProtocol());
        return isGostOperationSuccess(result) ? R.ok() : R.err(result.getMsg());
    }

    /**
     * 根据规则的连接数/IP限制配置，决定是否需要连接限制器（复用转发规则自身ID作为限制器名称）
     */
    private Long resolveCLimiterId(Forward forward) {
        boolean hasConnLimit = forward.getConnLimit() != null && forward.getConnLimit() > 0;
        boolean hasIpLimit = forward.getIpLimit() != null && forward.getIpLimit() > 0;
        return (hasConnLimit || hasIpLimit) ? forward.getId() : null;
    }

    /**
     * 综合规则限速、套餐用户限速两个来源，取非零最小值作为该转发规则的最终限速；
     * 均未设置（或均为0）时不下发限速器。
     * legacySpeedLimitId 对应的是已下线的"隧道权限限速规则"功能，调用方现在总是传 null，
     * 保留这个参数只是为了不再牵动上层一串方法签名，属于安全的死代码，不影响行为。
     * 派生限速器统一命名为 "fwd_{forwardId}"，与 SpeedLimit 的纯数字ID命名空间区分，避免冲突。
     */
    private R updateEffectiveLimiter(Node inNode, Forward forward, Integer legacySpeedLimitId) {
        List<Integer> candidates = new ArrayList<>();

        if (forward.getSpeedLimit() != null && forward.getSpeedLimit() > 0) {
            candidates.add(forward.getSpeedLimit());
        }

        if (forward.getUserId() != null) {
            User user = userService.getById(forward.getUserId());
            if (user != null && user.getPackageId() != null) {
                PackagePlan plan = packagePlanService.getById(user.getPackageId());
                if (plan != null && plan.getUserSpeedLimit() != null && plan.getUserSpeedLimit() > 0) {
                    candidates.add(plan.getUserSpeedLimit());
                }
            }
        }

        if (legacySpeedLimitId != null) {
            SpeedLimit legacy = speedLimitService.getById(legacySpeedLimitId);
            if (legacy != null && legacy.getSpeed() != null && legacy.getSpeed() > 0) {
                candidates.add(legacy.getSpeed());
            }
        }

        String limiterName = "fwd_" + forward.getId();

        if (candidates.isEmpty()) {
            // 无限速来源：清理可能存在的旧派生限速器（忽略不存在的错误）
            GostUtil.DeleteLimiters(inNode.getId(), limiterName);
            return R.ok();
        }

        int effectiveMbps = Collections.min(candidates);
        String speedMBps = convertMbpsToMBps(effectiveMbps);

        GostDto result = GostUtil.UpdateLimiters(inNode.getId(), limiterName, speedMBps);
        if (result.getMsg() != null && result.getMsg().contains(GOST_NOT_FOUND_MSG)) {
            result = GostUtil.AddLimiters(inNode.getId(), limiterName, speedMBps);
        }
        return isGostOperationSuccess(result) ? R.ok(limiterName) : R.err("更新限速器失败：" + result.getMsg());
    }

    /**
     * Mbps 转 MB/s（除以8，保留1位小数），与 SpeedLimitServiceImpl.convertBitsToMBps 保持一致
     */
    private String convertMbpsToMBps(Integer speedMbps) {
        double mbs = speedMbps / 8.0;
        BigDecimal bd = new BigDecimal(mbs).setScale(1, RoundingMode.HALF_UP);
        return bd.doubleValue() + "";
    }

    /**
     * 更新链服务
     */
    private R updateChainService(Node inNode, String serviceName, List<String> outIps, Integer outPort, String protocol, String interfaceName) {
        // 创建新链
        List<String> remoteAddrs = buildOutAddrs(outIps, outPort);
        GostDto createResult = GostUtil.UpdateChains(inNode.getId(), serviceName, remoteAddrs, protocol, interfaceName);
        if (createResult.getMsg().contains(GOST_NOT_FOUND_MSG)) {
            createResult = GostUtil.AddChains(inNode.getId(), serviceName, remoteAddrs, protocol, interfaceName);
        }
        return isGostOperationSuccess(createResult) ? R.ok() : R.err(createResult.getMsg());
    }

    /**
     * 更新远程服务
     */
    private R updateRemoteService(Node outNode, String serviceName, Forward forward, String protocol, String interfaceName) {
        // 创建新远程服务
        GostDto createResult = GostUtil.UpdateRemoteService(outNode.getId(), serviceName, forward.getOutPort(), forward.getRemoteAddr(), protocol, forward.getStrategy(), forward.getWeights(), interfaceName);
        if (createResult.getMsg().contains(GOST_NOT_FOUND_MSG)) {
            createResult = GostUtil.AddRemoteService(outNode.getId(), serviceName, forward.getOutPort(), forward.getRemoteAddr(), protocol, forward.getStrategy(), forward.getWeights(), interfaceName);
        }
        return isGostOperationSuccess(createResult) ? R.ok() : R.err(createResult.getMsg());
    }

    /**
     * 更新主服务
     */
    private R updateMainService(Node inNode, String serviceName, Forward forward, Integer limiter, Integer tunnelType, Tunnel tunnel, String strategy, String interfaceName) {
        Long climiter = resolveCLimiterId(forward);
        if (climiter != null) {
            GostDto climiterResult = GostUtil.UpdateCLimiters(inNode.getId(), climiter, forward.getConnLimit(), forward.getIpLimit());
            if (climiterResult.getMsg() != null && climiterResult.getMsg().contains(GOST_NOT_FOUND_MSG)) {
                climiterResult = GostUtil.AddCLimiters(inNode.getId(), climiter, forward.getConnLimit(), forward.getIpLimit());
            }
            if (!isGostOperationSuccess(climiterResult)) {
                return R.err(climiterResult.getMsg());
            }
        } else {
            // 限制已关闭，尝试清理可能存在的旧限制器（忽略不存在的错误）
            GostUtil.DeleteCLimiters(inNode.getId(), forward.getId());
        }

        R limiterResult = updateEffectiveLimiter(inNode, forward, limiter);
        if (limiterResult.getCode() != 0) {
            return limiterResult;
        }
        String effectiveLimiter = (String) limiterResult.getData();
        GostDto result = GostUtil.UpdateService(inNode.getId(), serviceName, forward.getInPort(), effectiveLimiter, forward.getRemoteAddr(), tunnelType, tunnel, strategy, forward.getWeights(), interfaceName, climiter, forward.getAcceptProxyProtocol(), forward.getSendProxyProtocol());

        if (result.getMsg().contains(GOST_NOT_FOUND_MSG)) {
            result = GostUtil.AddService(inNode.getId(), serviceName, forward.getInPort(), effectiveLimiter, forward.getRemoteAddr(), tunnelType, tunnel, strategy, forward.getWeights(), interfaceName, climiter, forward.getAcceptProxyProtocol(), forward.getSendProxyProtocol());
        }

        return isGostOperationSuccess(result) ? R.ok() : R.err(result.getMsg());
    }

    /**
     * 更新转发状态为错误
     */
    private void updateForwardStatusToError(Forward forward) {
        forward.setStatus(FORWARD_STATUS_ERROR);
        this.updateById(forward);
    }

    /**
     * 检查隧道选择是否发生变化（隧道模式与设备组模式统一比较：显式隧道ID + 入口/出口设备组ID）
     */
    private boolean isTunnelChanged(Forward existForward, ForwardUpdateDto updateDto) {
        return isTunnelSelectionChanged(existForward.getTunnelId(), existForward.getInDeviceGroupId(), existForward.getOutDeviceGroupId(),
                updateDto.getTunnelId(), updateDto.getInDeviceGroupId(), updateDto.getOutDeviceGroupId());
    }

    private boolean isTunnelSelectionChanged(Integer oldTunnelId, Long oldInGroupId, Long oldOutGroupId,
                                              Integer newTunnelId, Long newInGroupId, Long newOutGroupId) {
        return !Objects.equals(oldTunnelId, newTunnelId)
                || !Objects.equals(oldInGroupId, newInGroupId)
                || !Objects.equals(oldOutGroupId, newOutGroupId);
    }

    /**
     * 检查Gost操作是否成功
     */
    private boolean isGostOperationSuccess(GostDto gostResult) {
        return Objects.equals(gostResult.getMsg(), GOST_SUCCESS_MSG);
    }


    /**
     * 检查指定的入口端口是否可用（可排除指定的转发ID）
     */
    private boolean isInPortAvailable(Tunnel tunnel, Integer port, Long excludeForwardId) {
        // 获取入口节点信息
        Node inNode = nodeService.getNodeById(tunnel.getInNodeId());
        if (inNode == null) {
            return false;
        }

        // 检查端口是否在节点允许的范围内
        if (port < inNode.getPortSta() || port > inNode.getPortEnd()) {
            return false;
        }

        // 获取该节点上所有已被占用的端口（包括作为入口和出口使用的端口）
        Set<Integer> usedPorts = getAllUsedPortsOnNode(tunnel.getInNodeId(), excludeForwardId);

        // 检查端口是否已被占用（在节点级别检查，考虑入口和出口端口）
        return !usedPorts.contains(port);
    }

    /**
     * 为隧道分配一个可用的入口端口（可排除指定的转发ID）
     */
    private Integer allocateInPort(Tunnel tunnel, Long excludeForwardId) {
        return allocatePortForNode(tunnel.getInNodeId(), excludeForwardId);
    }

    /**
     * 为隧道分配一个可用的出口端口（可排除指定的转发ID）
     */
    private Integer allocateOutPort(Tunnel tunnel, Long excludeForwardId) {
        List<Long> outNodeIds = ExitFailover.allOutNodeIds(tunnel);
        if (outNodeIds.size() <= 1) {
            return allocatePortForNode(tunnel.getOutNodeId(), excludeForwardId);
        }
        // 有备用出口时，主出口和备用出口使用同一个出口端口：要在每个出口节点的端口范围里都可用
        return allocatePortForNodes(outNodeIds, excludeForwardId);
    }

    /**
     * 在多个节点上找同一个都空闲、且都在各自端口范围内的端口；没有则返回 null
     */
    private Integer allocatePortForNodes(List<Long> nodeIds, Long excludeForwardId) {
        int low = 1;
        int high = 65535;
        Set<Integer> usedPorts = new HashSet<>();
        for (Long nodeId : nodeIds) {
            Node node = nodeService.getNodeById(nodeId);
            if (node == null) {
                return null;
            }
            low = Math.max(low, node.getPortSta());
            high = Math.min(high, node.getPortEnd());
            usedPorts.addAll(getAllUsedPortsOnNode(nodeId, excludeForwardId));
        }
        return firstFreePort(low, high, usedPorts);
    }

    /** low..high 范围内第一个不在 usedPorts 里的端口，没有则返回 null */
    static Integer firstFreePort(int low, int high, Set<Integer> usedPorts) {
        for (int port = low; port <= high; port++) {
            if (!usedPorts.contains(port)) {
                return port;
            }
        }
        return null;
    }

    /**
     * 为指定节点分配一个可用端口（通用方法）
     *
     * @param nodeId           节点ID
     * @param excludeForwardId 要排除的转发ID
     * @return 可用端口号，如果没有可用端口则返回null
     */
    private Integer allocatePortForNode(Long nodeId, Long excludeForwardId) {
        // 获取节点信息
        Node node = nodeService.getNodeById(nodeId);
        if (node == null) {
            return null;
        }

        // 获取该节点上所有已被占用的端口（包括作为入口和出口使用的端口）
        Set<Integer> usedPorts = getAllUsedPortsOnNode(nodeId, excludeForwardId);

        // 在节点端口范围内寻找未使用的端口
        for (int port = node.getPortSta(); port <= node.getPortEnd(); port++) {
            if (!usedPorts.contains(port)) {
                return port;
            }
        }
        return null;
    }

    /**
     * 获取指定节点上所有已被占用的端口（包括入口和出口端口）
     *
     * @param nodeId           节点ID
     * @param excludeForwardId 要排除的转发ID
     * @return 已占用的端口集合
     */
    private Set<Integer> getAllUsedPortsOnNode(Long nodeId, Long excludeForwardId) {
        Set<Integer> usedPorts = new HashSet<>();

        // 1. 收集该节点作为入口时占用的端口
        List<Tunnel> inTunnels = tunnelService.list(new QueryWrapper<Tunnel>().eq("in_node_id", nodeId));
        if (!inTunnels.isEmpty()) {
            Set<Long> inTunnelIds = inTunnels.stream()
                    .map(Tunnel::getId)
                    .collect(Collectors.toSet());

            QueryWrapper<Forward> inQueryWrapper = new QueryWrapper<Forward>().in("tunnel_id", inTunnelIds);
            if (excludeForwardId != null) {
                inQueryWrapper.ne("id", excludeForwardId);
            }

            List<Forward> inForwards = this.list(inQueryWrapper);
            for (Forward forward : inForwards) {
                if (forward.getInPort() != null) {
                    usedPorts.add(forward.getInPort());
                }
            }
        }

        // 2. 收集该节点作为出口时占用的端口
        List<Tunnel> outTunnels = tunnelService.list(new QueryWrapper<Tunnel>().eq("out_node_id", nodeId));
        if (!outTunnels.isEmpty()) {
            Set<Long> outTunnelIds = outTunnels.stream()
                    .map(Tunnel::getId)
                    .collect(Collectors.toSet());

            QueryWrapper<Forward> outQueryWrapper = new QueryWrapper<Forward>().in("tunnel_id", outTunnelIds);
            if (excludeForwardId != null) {
                outQueryWrapper.ne("id", excludeForwardId);
            }

            List<Forward> outForwards = this.list(outQueryWrapper);
            for (Forward forward : outForwards) {
                if (forward.getOutPort() != null) {
                    usedPorts.add(forward.getOutPort());
                }
            }
        }

        // 3. 收集该节点作为入口/出口设备组时占用的端口（设备组模式转发无 Tunnel 记录，需单独查询）
        List<DeviceGroup> groupsOnNode = deviceGroupService.list(new QueryWrapper<DeviceGroup>().eq("node_id", nodeId));
        if (!groupsOnNode.isEmpty()) {
            Set<Long> groupIds = groupsOnNode.stream()
                    .map(DeviceGroup::getId)
                    .collect(Collectors.toSet());

            QueryWrapper<Forward> groupQueryWrapper = new QueryWrapper<Forward>()
                    .and(w -> w.in("in_device_group_id", groupIds).or().in("out_device_group_id", groupIds));
            if (excludeForwardId != null) {
                groupQueryWrapper.ne("id", excludeForwardId);
            }

            List<Forward> groupForwards = this.list(groupQueryWrapper);
            for (Forward forward : groupForwards) {
                if (forward.getInDeviceGroupId() != null && groupIds.contains(forward.getInDeviceGroupId()) && forward.getInPort() != null) {
                    usedPorts.add(forward.getInPort());
                }
                if (forward.getOutDeviceGroupId() != null && groupIds.contains(forward.getOutDeviceGroupId()) && forward.getOutPort() != null) {
                    usedPorts.add(forward.getOutPort());
                }
            }
        }

        // 4. 收集该节点作为故障转移备用出口时占用的端口（备用出口上部署的远端服务用的也是规则的出口端口）
        QueryWrapper<Forward> backupQuery = new QueryWrapper<Forward>()
                .isNotNull("backup_out_node_ids")
                .ne("backup_out_node_ids", "");
        if (excludeForwardId != null) {
            backupQuery.ne("id", excludeForwardId);
        }
        for (Forward forward : this.list(backupQuery)) {
            if (forward.getOutPort() != null && ExitFailover.parse(forward.getBackupOutNodeIds()).contains(nodeId)) {
                usedPorts.add(forward.getOutPort());
            }
        }

        // 5. 收集该节点作为链式出口某一跳时占用的中继端口（链式出口设备组没有自己的节点，第 3 步查不到）
        QueryWrapper<Forward> chainQuery = new QueryWrapper<Forward>()
                .isNotNull("chain_hops")
                .ne("chain_hops", "");
        if (excludeForwardId != null) {
            chainQuery.ne("id", excludeForwardId);
        }
        for (Forward forward : this.list(chainQuery)) {
            for (ChainExitHop hop : ChainExit.parse(forward.getChainHops())) {
                if (nodeId.equals(hop.getNodeId()) && hop.getPort() != null) {
                    usedPorts.add(hop.getPort());
                }
            }
        }

        return usedPorts;
    }


    /**
     * 构建服务名称，优化后减少重复查询
     */
    private String buildServiceName(Long forwardId, Integer userId, UserTunnel userTunnel) {
        int userTunnelId = (userTunnel != null) ? userTunnel.getId() : 0;
        return forwardId + "_" + userId + "_" + userTunnelId;
    }


    public void updateForwardA(Forward forward) {
        Tunnel tunnel = tunnelResolver.resolveTunnel(forward);
        if (tunnel == null) {
            return;
        }
        UserTunnel userTunnel = tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
        NodeInfo nodeInfo = getRequiredNodes(tunnel);
        if (nodeInfo.isHasError()) {
            return;
        }
        // 隧道级别的管理员指派限速已移除，限速统一由规则限速 + 套餐用户限速两者取更严格值决定
        updateGostServices(forward, tunnel, null, nodeInfo, userTunnel);
    }

    /** 限速刷新要逐条规则往节点发消息（节点离线时每条最多等 10 秒），放在单独的单线程里按顺序跑，不占公共线程池 */
    private static final ExecutorService limitRefreshExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "forward-limit-refresh");
        thread.setDaemon(true);
        return thread;
    });

    @Override
    public void refreshLimitsAfterCommit(Collection<Integer> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        List<Integer> ids = new ArrayList<>(new LinkedHashSet<>(userIds));
        Runnable task = () -> limitRefreshExecutor.execute(() -> refreshLimitsForUsers(ids));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
        } else {
            task.run();
        }
    }

    /**
     * 只处理正在运行（状态正常）的规则：已暂停或异常的规则服务不在运行，等它们恢复、保存时会按最新的套餐限速重新下发
     */
    private void refreshLimitsForUsers(List<Integer> userIds) {
        List<Forward> forwards = this.list(new QueryWrapper<Forward>()
                .in("user_id", userIds)
                .eq("status", FORWARD_STATUS_ACTIVE));
        log.info("套餐变化，刷新 {} 个用户名下 {} 条运行中规则的限速", userIds.size(), forwards.size());
        for (Forward forward : forwards) {
            try {
                synchronized (portAllocationLock) {
                    Forward current = this.getById(forward.getId());
                    if (current != null && Objects.equals(current.getStatus(), FORWARD_STATUS_ACTIVE)) {
                        refreshForwardLimits(current);
                    }
                }
            } catch (Exception e) {
                log.warn("刷新转发 {} 的限速失败: {}", forward.getId(), e.getMessage());
            }
        }
    }

    /**
     * 只更新入口节点上的主服务（限速器、连接限制器都挂在它上面），不动链和远程服务，
     * 也不会因为节点离线等原因把规则状态改成异常——离线的节点上线后，规则本身的同步重试机制会按最新配置补推
     */
    private void refreshForwardLimits(Forward forward) {
        Tunnel tunnel = resolveTunnelForStatus(forward);
        if (tunnel == null || tunnel.getStatus() == null || tunnel.getStatus() != TUNNEL_STATUS_ACTIVE) {
            return;
        }
        UserTunnel userTunnel = tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
        if (isGrantInactive(forward, userTunnel) || isOwnerInactive(forward)) {
            return;
        }
        String serviceName = buildServiceName(forward.getId(), forward.getUserId(), userTunnel);
        String interfaceName = tunnel.getType() != TUNNEL_TYPE_TUNNEL_FORWARD ? forward.getInterfaceName() : null;
        Node inNode = tunnel.getInNodeId() == null ? null : nodeService.getNodeById(tunnel.getInNodeId());
        R result = inNode == null ? R.err("入口节点不存在")
                : updateMainService(inNode, serviceName, forward, null, tunnel.getType(), tunnel, forward.getStrategy(), interfaceName);
        if (result.getCode() != 0) {
            log.warn("刷新转发 {} 的限速失败: {}", forward.getId(), result.getMsg());
            enqueueForwardSyncTask(forward, tunnel, result.getMsg());
        }
    }

    @Override
    public R retrySyncForward(Long forwardId) {
        return retrySyncForward(forwardId, null);
    }

    @Override
    public R retrySyncForward(Long forwardId, String reportedServiceName) {
        synchronized (portAllocationLock) {
            Forward forward = this.getById(forwardId);
            if (forward == null) {
                return R.err("转发规则不存在（可能已被删除）");
            }
            return syncForwardConfig(forward, resolveTunnelForStatus(forward), reportedServiceName);
        }
    }

    private R syncForwardConfig(Forward forward, Tunnel tunnel, String reportedServiceName) {
        if (tunnel == null) {
            return R.err("隧道不存在");
        }
        UserTunnel userTunnel = tunnelResolver.resolveUserTunnel(forward.getUserId(), forward);
        if (Objects.equals(forward.getStatus(), FORWARD_STATUS_PAUSED)) {
            // 暂停补偿只停止已有服务，避免重新开启监听。
            return pauseDeployedServices(forward, tunnel, userTunnel, reportedServiceName);
        }
        if (isGrantInactive(forward, userTunnel) || isOwnerInactive(forward)) {
            if (!updateForwardStatus(forward.getId(), FORWARD_STATUS_PAUSED)) {
                return R.err("更新状态失败");
            }
            return pauseDeployedServices(forward, tunnel, userTunnel, reportedServiceName);
        }
        if (tunnel.getStatus() != TUNNEL_STATUS_ACTIVE) {
            return R.err("隧道已禁用");
        }
        NodeInfo nodeInfo = getRequiredNodes(tunnel);
        if (nodeInfo.isHasError()) {
            return R.err(nodeInfo.getErrorMessage());
        }
        R pushResult = updateGostServices(forward, tunnel, null, nodeInfo, userTunnel);
        if (pushResult.getCode() == 0 && !Objects.equals(forward.getStatus(), FORWARD_STATUS_ACTIVE)
                && !updateForwardStatus(forward.getId(), FORWARD_STATUS_ACTIVE)) {
            return R.err("更新状态失败");
        }
        return keepActiveIfNodeOffline(forward, pushResult);
    }

    /**
     * 节点更新配置时会关闭旧服务再启动新服务，暂停状态随之丢失。已暂停的规则仍要同步配置，
     * 否则恢复时用的是旧配置，所以推送后立刻重新暂停；任何一步失败都返回错误，由队列继续重试。
     */
    R keepPausedAfterPush(Forward forward, Tunnel tunnel, String serviceName, R pushResult) {
        if (pushResult.getCode() != 0) {
            // 推送失败时规则被标成了异常，不还原的话下次重试就不再重新暂停，规则会恢复运行
            forward.setStatus(FORWARD_STATUS_PAUSED);
            restorePausedStatus(forward.getId());
            return pushResult;
        }
        return pauseOnNodes(tunnel, serviceName);
    }

    private R pauseOnNodes(Tunnel tunnel, String serviceName) {
        List<String> errors = new ArrayList<>();
        if (tunnel.getInNodeId() == null) {
            errors.add("入口节点不存在");
        } else {
            collectPauseError(errors, tunnel.getInNodeId(), pauseOnNode(tunnel.getInNodeId(), serviceName));
        }
        if (tunnel.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            if (tunnel.getOutNodeId() == null) {
                errors.add("出口节点不存在");
            }
            for (Long outNodeId : ExitFailover.allOutNodeIds(tunnel)) {
                collectPauseError(errors, outNodeId, pauseRemoteOnNode(outNodeId, serviceName));
            }
            for (Map.Entry<Long, String> hop : chainHopServicesAfterFirst(tunnel, serviceName)) {
                collectPauseError(errors, hop.getKey(), pauseRemoteOnNode(hop.getKey(), hop.getValue()));
            }
        }
        return errors.isEmpty() ? R.ok() : R.err(String.join("，", errors));
    }

    private void collectPauseError(List<String> errors, Long nodeId, GostDto result) {
        if (!isGostOperationSuccess(result)) {
            errors.add("节点 " + nodeId + " 暂停失败：" + result.getMsg());
        }
    }

    /**
     * 设备组模式的规则，入口 / 出口设备组都还在但没有绑定设备（或设备已被删除）时的占位隧道：
     * 只带设备组当前的节点 ID（可能为空），用于暂停 / 恢复时照常记录状态；设备组被删了返回 null
     */
    Tunnel unassignedDeviceTunnel(Forward forward) {
        if (forward.getTunnelId() != null || forward.getInDeviceGroupId() == null) {
            return null;
        }
        DeviceGroup inGroup = deviceGroupService.getById(forward.getInDeviceGroupId());
        if (inGroup == null) {
            return null;
        }
        DeviceGroup outGroup = null;
        if (forward.getOutDeviceGroupId() != null) {
            outGroup = deviceGroupService.getById(forward.getOutDeviceGroupId());
            if (outGroup == null) {
                return null;
            }
        }
        Tunnel tunnel = new Tunnel();
        tunnel.setStatus(TUNNEL_STATUS_ACTIVE);
        tunnel.setType(outGroup != null ? TUNNEL_TYPE_TUNNEL_FORWARD : 1);
        tunnel.setInNodeId(inGroup.getNodeId());
        tunnel.setOutNodeId(outGroup != null ? outGroup.getNodeId() : null);
        return tunnel;
    }

    R saveStatusPendingSync(Forward forward, Tunnel tunnel, int targetStatus, String reason) {
        return saveStatusPendingSync(forward, tunnel, targetStatus, reason, null);
    }

    private R saveStatusPendingSync(Forward forward, Tunnel tunnel, int targetStatus, String reason, String reportedServiceName) {
        if (!updateForwardStatus(forward.getId(), targetStatus)) {
            return R.err("更新状态失败");
        }
        String operation = targetStatus == FORWARD_STATUS_PAUSED ? "暂停" : "恢复";
        log.warn("转发 {} 已记为{}，但未能同步到节点：{}", forward.getId(), operation, reason);
        enqueueForwardSyncTask(forward, tunnel, reason, reportedServiceName);
        return okWithMsg("服务已" + operation);
    }

    private boolean updateForwardStatus(Long forwardId, int status) {
        return this.update(null, new UpdateWrapper<Forward>().eq("id", forwardId)
                .set("status", status).set("updated_time", System.currentTimeMillis()));
    }

    /**
     * 运行中的规则重试推送失败时 updateGostServices 会把它标成异常；如果只是节点还离线，配置本身没问题，
     * 改回运行中（页面显示「未同步」），队列继续重试，节点上线后推送成功即恢复正常；节点在线却推送失败的仍保持异常
     */
    R keepActiveIfNodeOffline(Forward forward, R pushResult) {
        if (pushResult.getCode() != 0 && isNodeOfflineFailure(pushResult)) {
            forward.setStatus(FORWARD_STATUS_ACTIVE);
            restoreActiveStatus(forward.getId());
        }
        return pushResult;
    }

    void restoreActiveStatus(Long forwardId) {
        this.update(null, new UpdateWrapper<Forward>().eq("id", forwardId).set("status", FORWARD_STATUS_ACTIVE));
    }

    void restorePausedStatus(Long forwardId) {
        this.update(null, new UpdateWrapper<Forward>().eq("id", forwardId).set("status", FORWARD_STATUS_PAUSED));
    }

    GostDto pauseOnNode(Long nodeId, String serviceName) {
        return GostUtil.PauseService(nodeId, serviceName);
    }

    GostDto pauseRemoteOnNode(Long nodeId, String serviceName) {
        return GostUtil.PauseRemoteService(nodeId, serviceName);
    }


    // ========== 内部数据类 ==========

    /**
     * 用户信息封装类
     */
    @Data
    private static class UserInfo {
        private final Integer userId;
        private final Integer roleId;
        private final String userName;
    }

    /**
     * 用户权限检查结果
     */
    @Data
    private static class UserPermissionResult {
        private final boolean hasError;
        private final String errorMessage;
        private final Integer limiter;
        private final UserTunnel userTunnel;

        private UserPermissionResult(boolean hasError, String errorMessage, Integer limiter, UserTunnel userTunnel) {
            this.hasError = hasError;
            this.errorMessage = errorMessage;
            this.limiter = limiter;
            this.userTunnel = userTunnel;
        }

        public static UserPermissionResult success(Integer limiter, UserTunnel userTunnel) {
            return new UserPermissionResult(false, null, limiter, userTunnel);
        }

        public static UserPermissionResult error(String errorMessage) {
            return new UserPermissionResult(true, errorMessage, null, null);
        }
    }

    /**
     * 端口分配结果
     */
    @Data
    private static class PortAllocation {
        private final boolean hasError;
        private final String errorMessage;
        private final Integer inPort;
        private final Integer outPort;

        private PortAllocation(boolean hasError, String errorMessage, Integer inPort, Integer outPort) {
            this.hasError = hasError;
            this.errorMessage = errorMessage;
            this.inPort = inPort;
            this.outPort = outPort;
        }

        public static PortAllocation success(Integer inPort, Integer outPort) {
            return new PortAllocation(false, null, inPort, outPort);
        }

        public static PortAllocation error(String errorMessage) {
            return new PortAllocation(true, errorMessage, null, null);
        }
    }

    /**
     * 节点信息封装类
     */
    @Data
    private static class NodeInfo {
        private final boolean hasError;
        private final String errorMessage;
        private final Node inNode;
        private final Node outNode;

        private NodeInfo(boolean hasError, String errorMessage, Node inNode, Node outNode) {
            this.hasError = hasError;
            this.errorMessage = errorMessage;
            this.inNode = inNode;
            this.outNode = outNode;
        }

        public static NodeInfo success(Node inNode, Node outNode) {
            return new NodeInfo(false, null, inNode, outNode);
        }

        public static NodeInfo error(String errorMessage) {
            return new NodeInfo(true, errorMessage, null, null);
        }
    }

}
