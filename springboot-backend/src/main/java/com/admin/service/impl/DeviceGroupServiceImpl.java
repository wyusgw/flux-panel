package com.admin.service.impl;

import com.admin.common.dto.DeviceGroupChainHopDto;
import com.admin.common.dto.DeviceGroupDto;
import com.admin.common.dto.DeviceGroupUpdateDto;
import com.admin.common.dto.NodeDto;
import com.admin.common.dto.NodeUpdateDto;
import com.admin.common.dto.UserDeviceGroupDto;
import com.admin.common.dto.UserDeviceGroupUpdateDto;
import com.admin.common.interceptor.ReadOnlyInterceptor;
import com.admin.common.lang.R;
import com.admin.common.utils.ExitFailover;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.MenuPermission;
import com.admin.common.utils.TunnelResolver;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.DeviceGroup;
import com.admin.entity.DeviceGroupChainHop;
import com.admin.entity.DeviceGroupUserGroupRelation;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.NodeGroup;
import com.admin.entity.NodeGroupRelation;
import com.admin.mapper.NodeGroupMapper;
import com.admin.mapper.NodeGroupRelationMapper;
import com.admin.entity.User;
import com.admin.mapper.DeviceGroupChainHopMapper;
import com.admin.mapper.DeviceGroupMapper;
import com.admin.mapper.DeviceGroupUserGroupRelationMapper;
import com.admin.entity.SingleTunnelGroup;
import com.admin.service.DeviceGroupService;
import com.admin.service.DeviceCategoryService;
import com.admin.service.FlowBillingHistory;
import com.admin.service.ForwardService;
import com.admin.service.NodeService;
import com.admin.service.SingleTunnelGroupService;
import com.admin.service.UserService;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class DeviceGroupServiceImpl extends ServiceImpl<DeviceGroupMapper, DeviceGroup> implements DeviceGroupService {

    private static final String ERROR_NODE_NOT_FOUND = "所属节点不存在";
    private static final String ERROR_GROUP_NOT_FOUND = "设备组不存在";
    private static final String ERROR_CREATE_FAILED = "设备组创建失败";
    private static final String ERROR_UPDATE_FAILED = "设备组更新失败";
    private static final String ERROR_IN_USE = "该设备组仍被转发规则使用，请先删除相关规则";
    private static final String ERROR_IN_USE_AS_HOP = "该设备组仍被链式出口设备组用作某一跳，请先修改相关链式出口设备组";
    private static final String SUCCESS_UPDATE_MSG = "设备组更新成功";
    private static final String SUCCESS_DELETE_MSG = "设备组删除成功";
    private static final int MAX_CHAIN_HOPS = 3;

    @Autowired
    private NodeService nodeService;

    @Autowired
    private NodeGroupMapper nodeGroupMapper;

    @Autowired
    private NodeGroupRelationMapper nodeGroupRelationMapper;

    @Autowired
    private FlowBillingHistory flowBillingHistory;

    @Autowired
    @Lazy
    private UserService userService;

    @Autowired
    @Lazy
    private ForwardService forwardService;

    @Autowired
    @Lazy
    private ViteConfigService viteConfigService;

    @Autowired
    @Lazy
    private SingleTunnelGroupService singleTunnelGroupService;

    @Autowired
    @Lazy
    private com.admin.service.NodeTrafficCycleService nodeTrafficCycleService;

    @Autowired
    private DeviceGroupChainHopMapper chainHopMapper;

    @Autowired
    private DeviceGroupUserGroupRelationMapper userGroupRelationMapper;

    @Autowired
    private DeviceCategoryService categories;

    @Override
    @Transactional
    public R createDeviceGroup(DeviceGroupDto dto) {
        if (dto.getCategoryId() != null && !categories.lockForAssignment(dto.getCategoryId())) {
            return R.err("设备分组不存在，请刷新后重试");
        }
        if (dto.getNode() == null) {
            return createDeviceGroupRecord(dto);
        }
        R nodeResult = saveGroupNode(dto.getDirection(), dto.getNodeId(), dto.getNode(), dto.getNodeGroupIds());
        if (nodeResult.getCode() != 0) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return nodeResult;
        }
        dto.setNodeId((Long) nodeResult.getData());
        R result = createDeviceGroupRecord(dto);
        if (result.getCode() != 0) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return result;
    }

    private R createDeviceGroupRecord(DeviceGroupDto dto) {
        boolean isChain = "chain".equals(dto.getDirection());

        String allowedOut = normalizeAllowedOutGroupIds(dto.getAllowedOutGroupIds());
        if (ALLOWED_OUT_INVALID.equals(allowedOut)) {
            return R.err(ERROR_ALLOWED_OUT_FORMAT);
        }
        String allowedIn = normalizeAllowedOutGroupIds(dto.getAllowedInGroupIds());
        if (ALLOWED_OUT_INVALID.equals(allowedIn)) {
            return R.err(ERROR_ALLOWED_IN_FORMAT);
        }
        if (!validDirectMode(dto.getDirectForwardMode())) {
            return R.err("直接转发策略不正确");
        }
        Long failoverId = isExitDirection(normalizeDirection(dto.getDirection())) && dto.getFailoverGroupId() != null && dto.getFailoverGroupId() > 0
                ? dto.getFailoverGroupId() : null;
        R failoverCheck = validateFailoverGroupId(failoverId, null);
        if (failoverCheck.getCode() != 0) {
            return failoverCheck;
        }

        if (isChain) {
            R hopsCheck = validateChainHops(dto.getChainHops(), null);
            if (hopsCheck.getCode() != 0) {
                return hopsCheck;
            }
        } else {
            if (dto.getNodeId() == null) {
                return R.err("所属节点不能为空");
            }
            Node node = nodeService.getById(dto.getNodeId());
            if (node == null) {
                return R.err(ERROR_NODE_NOT_FOUND);
            }
        }

        DeviceGroup group = new DeviceGroup();
        group.setName(dto.getName());
        group.setNodeId(isChain ? null : dto.getNodeId());
        group.setDirection(normalizeDirection(dto.getDirection()));
        // 协议留空表示未选择（保存为空串），实际建立隧道时由 TunnelResolver 按 TLS 处理
        group.setProtocol(dto.getProtocol() == null ? "" : dto.getProtocol().trim());
        group.setRatio(dto.getRatio() != null ? dto.getRatio() : BigDecimal.ONE);
        group.setHideInProbe(dto.getHideInProbe() != null ? dto.getHideInProbe() : 0);
        group.setRemark(dto.getRemark());
        group.setAllowedOutGroupIds(isEntryDirection(group.getDirection()) ? allowedOut : null);
        group.setAllowedInGroupIds(isExitDirection(group.getDirection()) ? allowedIn : null);
        group.setFailoverGroupId(failoverId);
        group.setDirectForwardMode(DeviceGroup.resolveDirectForwardMode(group.getDirection(), dto.getDirectForwardMode()));
        group.setUdpSourceInOut(isEntryDirection(group.getDirection()) && Boolean.TRUE.equals(dto.getUdpSourceInOut()) ? 1 : 0);
        group.setCategoryId(dto.getCategoryId());
        group.setSort(dto.getSort() != null ? dto.getSort() : 0);

        long currentTime = System.currentTimeMillis();
        group.setCreatedTime(currentTime);
        group.setUpdatedTime(currentTime);
        group.setStatus(1);

        boolean result = this.save(group);
        if (!result) {
            return R.err(ERROR_CREATE_FAILED);
        }

        syncUserGroupRelations(group.getId(), dto.getUserGroupIds());

        if (isChain) {
            saveChainHops(group.getId(), dto.getChainHops());
        }
        if (group.getNodeId() != null && !Integer.valueOf(0).equals(group.getHideInProbe())) {
            notifyProbeVisibilityChanged();
        }

        return R.ok();
    }

    /**
     * 校验链式出口配置：1~{@value #MAX_CHAIN_HOPS} 跳，且每一跳指向的设备组必须存在、
     * 是 direction = "outbound" 的设备组（不支持嵌套链式出口，避免出现循环引用）。
     * excludeGroupId 用于更新时排除自身（理论上不会出现自引用，这里仅作防御）。
     */
    private R validateChainHops(List<DeviceGroupChainHopDto> hops, Long excludeGroupId) {
        if (hops == null || hops.isEmpty()) {
            return R.err("链式出口至少需要配置 1 跳");
        }
        if (hops.size() > MAX_CHAIN_HOPS) {
            return R.err("链式出口最多支持 " + MAX_CHAIN_HOPS + " 跳");
        }
        for (int i = 0; i < hops.size(); i++) {
            Long targetId = hops.get(i).getTargetDeviceGroupId();
            if (targetId == null) {
                return R.err("第 " + (i + 1) + " 跳未选择出口设备组");
            }
            if (excludeGroupId != null && targetId.equals(excludeGroupId)) {
                return R.err("第 " + (i + 1) + " 跳不能选择自身");
            }
            DeviceGroup target = this.getById(targetId);
            if (target == null) {
                return R.err("第 " + (i + 1) + " 跳选择的设备组不存在");
            }
            if (!"outbound".equals(target.getDirection())) {
                return R.err("第 " + (i + 1) + " 跳「" + target.getName() + "」不是出口设备组，链式出口的每一跳都必须是出口设备组");
            }
        }
        return R.ok();
    }

    /**
     * 覆盖式保存链式出口的跳配置：先清空该设备组名下的旧配置，再按提交顺序写入新配置。
     */
    private void saveChainHops(Long deviceGroupId, List<DeviceGroupChainHopDto> hops) {
        chainHopMapper.delete(new QueryWrapper<DeviceGroupChainHop>().eq("device_group_id", deviceGroupId));
        if (hops == null || hops.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        int order = 1;
        for (DeviceGroupChainHopDto hopDto : hops) {
            DeviceGroupChainHop hop = new DeviceGroupChainHop();
            hop.setDeviceGroupId(deviceGroupId);
            hop.setHopOrder(order++);
            hop.setTargetDeviceGroupId(hopDto.getTargetDeviceGroupId());
            hop.setMux(Boolean.TRUE.equals(hopDto.getMux()) ? 1 : 0);
            hop.setCreatedTime(now);
            chainHopMapper.insert(hop);
        }
    }

    @Override
    public R getAllDeviceGroups(boolean withFlow) {
        return listVisibleDeviceGroups(userService.getById(JwtUtil.getUserIdFromToken()), withFlow);
    }

    @Override
    public R listVisibleDeviceGroups(User user) {
        return listVisibleDeviceGroups(user, false);
    }

    private R listVisibleDeviceGroups(User user, boolean withFlow) {
        if (user == null) {
            return R.err("用户不存在");
        }
        boolean isAdmin = Integer.valueOf(0).equals(user.getRoleId());
        List<DeviceGroup> groups;
        if (isAdmin) {
            groups = this.list(new QueryWrapper<DeviceGroup>().orderByAsc("sort", "id"));
        } else {
            Long userId = user.getId();
            List<Long> memberships = user.getGroupIds();

            // 可见范围：管理员建立的设备组（按用户组多对多关系再过滤一次）；或自己名下的单端隧道设备组
            QueryWrapper<DeviceGroup> query = new QueryWrapper<DeviceGroup>().orderByAsc("sort", "id");
            query.and(w -> {
                w.and(w2 -> w2.isNull("owner_user_id"));
                w.or().eq("owner_user_id", userId);
            });
            // 普通用户不应看到对所有人隐藏的设备组
            query.ne("hide_in_probe", 2);
            List<DeviceGroup> candidates = this.list(query);

            // 管理员建立的设备组（owner_user_id 为空）按其绑定的用户组列表过滤：
            // 未绑定任何用户组表示对所有人可见，否则要求当前用户所在用户组在列表内；
            // 单端隧道设备组（owner_user_id 非空）已经按拥有者过滤过，不受用户组限制
            List<Long> adminGroupIds = candidates.stream()
                    .filter(g -> g.getOwnerUserId() == null)
                    .map(DeviceGroup::getId)
                    .collect(Collectors.toList());
            Map<Long, List<Long>> userGroupIdsByGroup = loadUserGroupIds(adminGroupIds);
            groups = candidates.stream()
                    .filter(g -> {
                        if (g.getOwnerUserId() != null) {
                            return true;
                        }
                        List<Long> allowed = userGroupIdsByGroup.getOrDefault(g.getId(), Collections.emptyList());
                        return allowed.isEmpty() || !Collections.disjoint(memberships, allowed);
                    })
                    .collect(Collectors.toList());
        }

        attachUserGroupIds(groups);

        Map<Long, Node> nodeMap = new HashMap<>();
        for (DeviceGroup group : groups) {
            if (group.getNodeId() != null && !nodeMap.containsKey(group.getNodeId())) {
                Node node = nodeService.getById(group.getNodeId());
                if (node != null) {
                    nodeMap.put(group.getNodeId(), node);
                }
            }
        }

        Map<Long, Long> usage = withFlow && isAdmin
                && MenuPermission.allowsEndpoint(user.getMenuPermissions(), "/api/v1/deviceGroup/clearFlow")
                ? nodeTrafficCycleService.usedBytesByNode(nodeMap.keySet()) : Collections.emptyMap();

        // 链式出口设备组没有自己的物理节点，改为展示每一跳目标设备组的名称/节点名，
        // 一次性查出所有设备组，避免在循环里逐条查询
        Map<Long, DeviceGroup> groupById = this.list().stream()
                .collect(Collectors.toMap(DeviceGroup::getId, g -> g, (a, b) -> a));

        // 单端组名称一次性批量解析，避免在循环里逐条查询
        Map<Long, String> singleTunnelGroupNameMap = new HashMap<>();
        for (SingleTunnelGroup g : singleTunnelGroupService.list()) {
            singleTunnelGroupNameMap.put(g.getId(), g.getName());
        }

        List<Map<String, Object>> result = groups.stream().map(group -> {
            Node node = nodeMap.get(group.getNodeId());
            Map<String, Object> item = new HashMap<>();
            item.put("id", group.getId());
            item.put("name", group.getName());
            item.put("nodeId", group.getNodeId());
            item.put("direction", group.getDirection() == null ? "inbound" : group.getDirection());
            item.put("protocol", group.getProtocol() == null ? "tls" : group.getProtocol());
            item.put("ownerUserId", group.getOwnerUserId());
            item.put("singleTunnelGroupId", group.getSingleTunnelGroupId());
            item.put("singleTunnelGroupName", group.getSingleTunnelGroupId() != null
                    ? singleTunnelGroupNameMap.get(group.getSingleTunnelGroupId())
                    : null);
            // 普通用户的节点列表按设备组权限过滤；同时在此返回已验证可见的节点摘要，
            // 供节点状态页与设备组保持同一份可见性数据，避免两个接口筛选不同步。
            if (node != null) {
                item.put("nodeName", node.getName());
                if (usage.containsKey(node.getId())) {
                    item.put("usedFlow", usage.get(node.getId()));
                }
                Map<String, Object> nodeInfo = new HashMap<>();
                nodeInfo.put("id", node.getId());
                nodeInfo.put("name", node.getName());
                nodeInfo.put("ip", node.getIp());
                nodeInfo.put("version", node.getVersion());
                nodeInfo.put("portSta", node.getPortSta());
                nodeInfo.put("portEnd", node.getPortEnd());
                nodeInfo.put("portRanges", node.getPortRanges());
                nodeInfo.put("status", node.getStatus());
                item.put("node", nodeInfo);
            } else if (!"chain".equals(group.getDirection())) {
                item.put("nodeName", null);
            }
            item.put("userGroupIds", group.getUserGroupIds());
            item.put("allowedOutGroupIds", group.getAllowedOutGroupIds());
            item.put("allowedInGroupIds", group.getAllowedInGroupIds());
            item.put("failoverGroupId", group.getFailoverGroupId() == null ? 0 : group.getFailoverGroupId());
            item.put("directForwardMode", group.effectiveDirectForwardMode());
            item.put("udpSourceInOut", group.getUdpSourceInOut() != null && group.getUdpSourceInOut() == 1);
            item.put("ratio", group.getRatio());
            item.put("hideInProbe", group.getHideInProbe());
            item.put("sort", group.getSort());
            if (isAdmin) {
                item.put("categoryId", group.getCategoryId());
                item.put("remark", group.getRemark());
                item.put("offlineGraceEnabled", group.getOfflineGraceEnabled() != null && group.getOfflineGraceEnabled() == 1);
                item.put("offlineGraceSeconds", group.getOfflineGraceSeconds());
                item.put("offlineRetainEnabled", group.getOfflineRetainEnabled() != null && group.getOfflineRetainEnabled() == 1);
                item.put("offlineRetainSeconds", group.getOfflineRetainSeconds());
            }
            if ("chain".equals(group.getDirection())) {
                List<DeviceGroupChainHop> hops = chainHopMapper.selectList(new QueryWrapper<DeviceGroupChainHop>()
                        .eq("device_group_id", group.getId())
                        .orderByAsc("hop_order"));
                List<Map<String, Object>> hopList = hops.stream().map(hop -> {
                    Map<String, Object> hopItem = new HashMap<>();
                    hopItem.put("hopOrder", hop.getHopOrder());
                    hopItem.put("targetDeviceGroupId", hop.getTargetDeviceGroupId());
                    hopItem.put("mux", hop.getMux() != null && hop.getMux() == 1);
                    DeviceGroup targetGroup = groupById.get(hop.getTargetDeviceGroupId());
                    if (targetGroup != null) {
                        hopItem.put("targetName", targetGroup.getName());
                        Node targetNode = targetGroup.getNodeId() != null ? nodeService.getById(targetGroup.getNodeId()) : null;
                        hopItem.put("targetNodeName", targetNode != null ? targetNode.getName() : null);
                        // 转发规则列表按各跳设备是否在线显示链式出口的状态
                        hopItem.put("targetNodeStatus", targetNode != null ? targetNode.getStatus() : null);
                    }
                    return hopItem;
                }).collect(Collectors.toList());
                item.put("chainHops", hopList);
            }
            return item;
        }).collect(Collectors.toList());

        return R.ok(result);
    }

    @Override
    public List<Long> getUserGroupIds(Long deviceGroupId) {
        return loadUserGroupIds(Collections.singletonList(deviceGroupId)).getOrDefault(deviceGroupId, Collections.emptyList());
    }

    @Override
    @Transactional
    public R updateDeviceGroup(DeviceGroupUpdateDto dto) {
        if (dto.getCategoryId() != null && !categories.lockForAssignment(dto.getCategoryId())) {
            return R.err("设备分组不存在，请刷新后重试");
        }
        if (dto.getNode() == null) {
            return updateDeviceGroupRecord(dto);
        }
        if (dto.getNodeId() != null) {
            // 先保存目标类型，再更新关联节点。
            R groupResult = updateDeviceGroupRecord(dto);
            if (groupResult.getCode() != 0) {
                return groupResult;
            }
            R nodeResult = saveGroupNode(dto.getDirection(), dto.getNodeId(), dto.getNode(), dto.getNodeGroupIds());
            if (nodeResult.getCode() != 0) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                return nodeResult;
            }
            return groupResult;
        }
        R nodeResult = saveGroupNode(dto.getDirection(), dto.getNodeId(), dto.getNode(), dto.getNodeGroupIds());
        if (nodeResult.getCode() != 0) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return nodeResult;
        }
        dto.setNodeId((Long) nodeResult.getData());
        R result = updateDeviceGroupRecord(dto);
        if (result.getCode() != 0) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }
        return result;
    }

    private R updateDeviceGroupRecord(DeviceGroupUpdateDto dto) {
        DeviceGroup group = this.getOne(new QueryWrapper<DeviceGroup>().eq("id", dto.getId()).last("FOR UPDATE"));
        if (group == null) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }

        String direction = normalizeDirection(dto.getDirection());
        boolean isChain = "chain".equals(direction);

        if (!Objects.equals(group.getNodeId(), isChain ? null : dto.getNodeId())
                && isNodeBindingUsedByForwards(group.getId())) {
            return R.err("该设备组仍有转发使用，请先迁移相关转发规则，再更换绑定节点");
        }

        // 已有转发规则在用的设备组不能在链式出口和其它类型之间切换：规则按创建时的类型部署（链式出口部署在各跳的节点上），
        // 切换后规则记录的部署和设备组对不上
        if (isChain != "chain".equals(group.getDirection()) && isUsedByForwards(group.getId())) {
            return R.err("该设备组已被转发规则使用，不能在链式出口和其它类型之间切换");
        }
        if (!Objects.equals(group.getDirection(), direction)) {
            if (!isEntryDirection(direction) && forwardService.count(new QueryWrapper<Forward>()
                    .eq("in_device_group_id", group.getId())) > 0) {
                return R.err("该设备组仍被用作转发入口，请先修改相关转发规则");
            }
            if (!isExitDirection(direction)) {
                if (!isChain && forwardService.count(new QueryWrapper<Forward>().eq("out_device_group_id", group.getId())) > 0) {
                    return R.err("该设备组仍被用作转发出口，请先修改相关转发规则");
                }
                if (this.count(new QueryWrapper<DeviceGroup>().eq("failover_group_id", group.getId())) > 0) {
                    return R.err(ERROR_IN_USE_AS_FAILOVER);
                }
            }
            if (!"outbound".equals(direction) && chainHopMapper.selectCount(new QueryWrapper<DeviceGroupChainHop>()
                    .eq("target_device_group_id", group.getId())) > 0) {
                return R.err(ERROR_IN_USE_AS_HOP);
            }
        }

        String allowedOut = normalizeAllowedOutGroupIds(dto.getAllowedOutGroupIds());
        if (ALLOWED_OUT_INVALID.equals(allowedOut)) {
            return R.err(ERROR_ALLOWED_OUT_FORMAT);
        }
        String allowedIn = normalizeAllowedOutGroupIds(dto.getAllowedInGroupIds());
        if (ALLOWED_OUT_INVALID.equals(allowedIn)) {
            return R.err(ERROR_ALLOWED_IN_FORMAT);
        }
        if (!validDirectMode(dto.getDirectForwardMode())) {
            return R.err("直接转发策略不正确");
        }
        Long failoverId = isExitDirection(normalizeDirection(dto.getDirection())) && dto.getFailoverGroupId() != null && dto.getFailoverGroupId() > 0
                ? dto.getFailoverGroupId() : null;
        R failoverCheck = validateFailoverGroupId(failoverId, dto.getId());
        if (failoverCheck.getCode() != 0) {
            return failoverCheck;
        }

        if (isChain) {
            R hopsCheck = validateChainHops(dto.getChainHops(), dto.getId());
            if (hopsCheck.getCode() != 0) {
                return hopsCheck;
            }
        } else {
            if (dto.getNodeId() == null) {
                return R.err("所属节点不能为空");
            }
            Node node = nodeService.getById(dto.getNodeId());
            if (node == null) {
                return R.err(ERROR_NODE_NOT_FOUND);
            }
        }

        FlowBillingHistory.Rate previousRate = new FlowBillingHistory.Rate(false, group.getRatio());
        int previousDirectMode = Objects.requireNonNullElse(group.getDirectForwardMode(), 1);
        boolean previousUdpBinding = Integer.valueOf(1).equals(group.getUdpSourceInOut());
        String previousProtocol = TunnelResolver.effectiveExitProtocol(group.getProtocol());
        Long previousFailover = group.getFailoverGroupId();
        Long oldNodeId = group.getNodeId();
        Integer oldHideInProbe = group.getHideInProbe();

        group.setName(dto.getName());
        group.setNodeId(isChain ? null : dto.getNodeId());
        group.setDirection(direction);
        // 协议留空表示未选择（保存为空串），实际建立隧道时由 TunnelResolver 按 TLS 处理
        group.setProtocol(dto.getProtocol() == null ? "" : dto.getProtocol().trim());
        group.setRatio(dto.getRatio() != null ? dto.getRatio().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ONE);
        group.setHideInProbe(dto.getHideInProbe() != null ? dto.getHideInProbe() : 0);
        group.setRemark(dto.getRemark());
        group.setAllowedOutGroupIds(isEntryDirection(group.getDirection()) ? allowedOut : null);
        group.setAllowedInGroupIds(isExitDirection(group.getDirection()) ? allowedIn : null);
        group.setFailoverGroupId(failoverId);
        group.setDirectForwardMode(DeviceGroup.resolveDirectForwardMode(group.getDirection(), dto.getDirectForwardMode()));
        group.setUdpSourceInOut(isEntryDirection(group.getDirection()) && Boolean.TRUE.equals(dto.getUdpSourceInOut()) ? 1 : 0);
        if (dto.getSort() != null) {
            group.setSort(dto.getSort());
        }
        group.setUpdatedTime(System.currentTimeMillis());

        LambdaUpdateWrapper<DeviceGroup> update = Wrappers.<DeviceGroup>lambdaUpdate()
                .eq(DeviceGroup::getId, group.getId())
                .set(dto.getCategoryId() != null, DeviceGroup::getCategoryId, dto.getCategoryId())
                .set(group.getAllowedOutGroupIds() == null, DeviceGroup::getAllowedOutGroupIds, null)
                .set(group.getAllowedInGroupIds() == null, DeviceGroup::getAllowedInGroupIds, null)
                .set(group.getFailoverGroupId() == null, DeviceGroup::getFailoverGroupId, null)
                .set(isChain, DeviceGroup::getNodeId, null);
        boolean result = this.update(group, update);
        if (!result) {
            return R.err(ERROR_UPDATE_FAILED);
        }

        flowBillingHistory.recordChange(FlowBillingHistory.Source.DEVICE_GROUP, group.getId(), previousRate,
                new FlowBillingHistory.Rate(false, group.getRatio()), group.getUpdatedTime());
        flowBillingHistory.recordDeviceEntryChange(group.getId(), oldNodeId, group.getNodeId(), group.getUpdatedTime());
        Set<Long> previousUserGroups = new LinkedHashSet<>(getUserGroupIds(group.getId()));
        Set<Long> nextUserGroups = dto.getUserGroupIds() == null ? Set.of() : new LinkedHashSet<>(dto.getUserGroupIds());
        syncUserGroupRelations(group.getId(), dto.getUserGroupIds());

        if (isChain) {
            saveChainHops(group.getId(), dto.getChainHops());
        } else {
            // 类型从链式出口切换为其他类型时，清掉遗留的跳配置
            chainHopMapper.delete(new QueryWrapper<DeviceGroupChainHop>().eq("device_group_id", group.getId()));
        }

        // 若原来绑定的节点因本次修改（切换为链式出口，或更换了所属节点）不再被任何设备组引用，
        // 一并清理，避免残留成孤儿节点
        if (oldNodeId != null && !oldNodeId.equals(group.getNodeId())) {
            long remainingGroupCount = this.count(new QueryWrapper<DeviceGroup>().eq("node_id", oldNodeId));
            if (remainingGroupCount == 0 && forwardService.count(new QueryWrapper<Forward>()
                    .eq("in_device_group_id", group.getId())) == 0) {
                nodeService.deleteNode(oldNodeId);
            }
        }

        if (!Objects.equals(oldHideInProbe, group.getHideInProbe())
                || !Objects.equals(oldNodeId, group.getNodeId()) || !previousUserGroups.equals(nextUserGroups)) {
            notifyProbeVisibilityChanged();
        }
        Long demoUserId = ReadOnlyInterceptor.demoActor();
        boolean policyQueued = queuePolicySync(group, previousDirectMode, demoUserId);
        boolean refreshEntry = isEntryDirection(direction) && (previousUdpBinding != Integer.valueOf(1).equals(group.getUdpSourceInOut())
                || (dto.getNode() != null && (containsIpv6(dto.getNode().getIp()) || containsIpv6(dto.getNode().getServerIp()))));
        Set<Long> exitGroups = affectedExitGroups(group, previousProtocol, previousFailover);
        boolean configurationQueued = refreshEntry || !exitGroups.isEmpty();
        if (configurationQueued) {
            forwardService.queueDeviceGroupSync(group.getId(), refreshEntry, exitGroups, demoUserId);
        }
        if (policyQueued || configurationQueued) {
            R response = R.ok();
            response.setMsg("设备组已保存，正在同步既有转发规则");
            return response;
        }
        return R.ok(SUCCESS_UPDATE_MSG);
    }

    private boolean queuePolicySync(DeviceGroup group, int previousMode, Long demoUserId) {
        int mode = group.effectiveDirectForwardMode();
        boolean changed = previousMode != mode;
        return (changed || mode != 1)
                && forwardService.queueIngressPolicySync(group.getId(), group.getNodeId(), mode, changed, demoUserId);
    }

    private static boolean containsIpv6(String addresses) {
        return addresses != null && addresses.indexOf(':') >= 0;
    }

    private Set<Long> affectedExitGroups(DeviceGroup group, String previousProtocol, Long previousFailover) {
        if ("chain".equals(group.getDirection())) {
            return Set.of(group.getId());
        }
        if (!isExitDirection(group.getDirection())) {
            return Set.of();
        }
        Set<Long> affected = new LinkedHashSet<>();
        if (!previousProtocol.equals(TunnelResolver.effectiveExitProtocol(group.getProtocol()))) {
            affected.add(group.getId());
            chainHopMapper.selectList(new QueryWrapper<DeviceGroupChainHop>().select("device_group_id")
                    .eq("target_device_group_id", group.getId())).forEach(hop -> affected.add(hop.getDeviceGroupId()));
        }
        if (!Objects.equals(previousFailover, group.getFailoverGroupId())) {
            affected.add(group.getId());
            affected.addAll(parentFailoverGroups(group.getId()));
        }
        return affected;
    }

    private R saveGroupNode(String direction, Long nodeId, NodeDto settings, List<Long> nodeGroupIds) {
        if ("chain".equals(normalizeDirection(direction))) {
            return R.err("链式出口不能绑定节点");
        }
        Set<Long> memberships = nodeGroupIds == null ? null : new LinkedHashSet<>(nodeGroupIds);
        if (memberships != null && !memberships.isEmpty() &&
                nodeGroupMapper.selectList(new QueryWrapper<NodeGroup>().select("id").in("id", memberships)
                        .orderByAsc("id").last("FOR UPDATE")).size() != memberships.size()) {
            return R.err("节点组不存在，请刷新后重试");
        }
        if (nodeId == null) {
            R result = nodeService.createNode(settings);
            if (result.getCode() != 0) return result;
            nodeId = ((Node) result.getData()).getId();
        } else {
            NodeUpdateDto update = new NodeUpdateDto();
            BeanUtils.copyProperties(settings, update);
            update.setId(nodeId);
            R result = nodeService.updateNode(update);
            if (result.getCode() != 0) return result;
        }
        if (memberships != null) syncNodeGroups(nodeId, memberships);
        return R.ok(nodeId);
    }

    private void syncNodeGroups(Long nodeId, Set<Long> memberships) {
        nodeGroupRelationMapper.delete(new QueryWrapper<NodeGroupRelation>().eq("node_id", nodeId));
        for (Long groupId : memberships) {
            NodeGroupRelation relation = new NodeGroupRelation();
            relation.setNodeId(nodeId);
            relation.setNodeGroupId(groupId);
            relation.setCreatedTime(System.currentTimeMillis());
            nodeGroupRelationMapper.insert(relation);
        }
        WebSocketServer.broadcastAfterCommit("{\"type\":\"nodeGroupsChanged\"}");
    }

    @Override
    @Transactional
    public R deleteDeviceGroup(Long id) {
        DeviceGroup group = this.getById(id);
        if (group == null) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }
        return doDeleteGroup(group);
    }

    private boolean isNodeBindingUsedByForwards(Long groupId) {
        if (isUsedByForwards(groupId)) {
            return true;
        }
        Set<Long> affected = new LinkedHashSet<>();
        chainHopMapper.selectList(new QueryWrapper<DeviceGroupChainHop>().select("device_group_id")
                .eq("target_device_group_id", groupId)).forEach(hop -> affected.add(hop.getDeviceGroupId()));
        affected.addAll(parentFailoverGroups(groupId));
        return !affected.isEmpty() && forwardService.count(new QueryWrapper<Forward>()
                .in("out_device_group_id", affected)) > 0;
    }

    private Set<Long> parentFailoverGroups(Long groupId) {
        Set<Long> visited = new LinkedHashSet<>();
        visited.add(groupId);
        Set<Long> frontier = Set.of(groupId);
        for (int depth = 0; depth < ExitFailover.MAX_BACKUPS && !frontier.isEmpty(); depth++) {
            frontier = this.list(new QueryWrapper<DeviceGroup>().select("id").in("failover_group_id", frontier))
                    .stream().map(DeviceGroup::getId).filter(visited::add).collect(Collectors.toSet());
        }
        visited.remove(groupId);
        return visited;
    }

    /**
     * 实际执行删除（用量校验 + 删除 + 链路清理 + 孤儿节点清理），供管理员删除与用户删除自己名下设备组复用
     */
    private boolean isUsedByForwards(Long groupId) {
        return forwardService.count(new QueryWrapper<Forward>()
                .eq("in_device_group_id", groupId)
                .or()
                .eq("out_device_group_id", groupId)) > 0;
    }

    private R doDeleteGroup(DeviceGroup group) {
        Long id = group.getId();

        long usageCount = forwardService.count(new QueryWrapper<Forward>()
                .eq("in_device_group_id", id)
                .or()
                .eq("out_device_group_id", id));
        if (usageCount > 0) {
            return R.err(ERROR_IN_USE);
        }

        long hopUsageCount = chainHopMapper.selectCount(new QueryWrapper<DeviceGroupChainHop>()
                .eq("target_device_group_id", id));
        if (hopUsageCount > 0) {
            return R.err(ERROR_IN_USE_AS_HOP);
        }

        boolean usedAsFailover = this.count(new QueryWrapper<DeviceGroup>().eq("failover_group_id", id)) > 0;
        if (usedAsFailover) {
            return R.err(ERROR_IN_USE_AS_FAILOVER);
        }

        boolean result = this.removeById(id);
        if (!result) {
            return R.err("设备组删除失败");
        }

        chainHopMapper.delete(new QueryWrapper<DeviceGroupChainHop>().eq("device_group_id", id));
        userGroupRelationMapper.delete(new QueryWrapper<DeviceGroupUserGroupRelation>().eq("device_group_id", id));

        // 若该节点不再被其他设备组引用，则一并删除节点本身，避免残留成需要"补全配置"的孤儿节点
        // （链式出口设备组没有自己的物理节点，nodeId 为空时无需处理）
        if (group.getNodeId() != null) {
            long remainingGroupCount = this.count(new QueryWrapper<DeviceGroup>().eq("node_id", group.getNodeId()));
            if (remainingGroupCount == 0) {
                nodeService.deleteNode(group.getNodeId());
            }
        }

        if (group.getNodeId() != null) {
            notifyProbeVisibilityChanged();
        }
        return R.ok(SUCCESS_DELETE_MSG);
    }

    private void notifyProbeVisibilityChanged() {
        WebSocketServer.broadcastProbeVisibilityAfterCommit();
    }

    // ------------------------- 单端隧道：普通用户自建设备组 -------------------------

    private static boolean validDirectMode(Integer mode) {
        return mode == null || (mode >= 0 && mode <= 2);
    }

    private R checkUserDeviceGroupEnabled() {
        com.admin.entity.ViteConfig config = viteConfigService.getOne(new QueryWrapper<com.admin.entity.ViteConfig>().eq("name", "user_device_group_enabled"));
        boolean enabled = config != null && "true".equals(config.getValue());
        return enabled ? R.ok() : R.err("站点未开启单端隧道自托管设备功能");
    }

    @Override
    @Transactional
    public R createUserDeviceGroup(Integer userId, UserDeviceGroupDto dto) {
        R enabledCheck = checkUserDeviceGroupEnabled();
        if (enabledCheck.getCode() != 0) {
            return enabledCheck;
        }
        if (!"inbound".equals(dto.getDirection()) && !"outbound".equals(dto.getDirection())) {
            return R.err("单端隧道只能选择入口或出口");
        }
        if (!validDirectMode(dto.getDirectForwardMode())) {
            return R.err("直接转发策略不正确");
        }
        if (dto.getSingleTunnelGroupId() != null && !singleTunnelGroupService.isOwnedByUser(dto.getSingleTunnelGroupId(), userId)) {
            return R.err("所选单端组不存在或无权限使用");
        }

        com.admin.common.dto.NodeDto nodeDto = new com.admin.common.dto.NodeDto();
        nodeDto.setName(dto.getName());
        nodeDto.setIp(dto.getEntryIp());
        nodeDto.setServerIp(dto.getServerIp());
        nodeDto.setPortSta(dto.getPortSta() != null ? dto.getPortSta() : 1000);
        nodeDto.setPortEnd(dto.getPortEnd() != null ? dto.getPortEnd() : 65535);
        nodeDto.setPortRanges(dto.getPortRanges());
        R nodeResult = nodeService.createNode(nodeDto);
        if (nodeResult.getCode() != 0) {
            return nodeResult;
        }
        Node node = (Node) nodeResult.getData();

        DeviceGroup group = new DeviceGroup();
        group.setName(dto.getName());
        group.setNodeId(node.getId());
        group.setDirection(dto.getDirection());
        group.setProtocol(dto.getProtocol() != null && !dto.getProtocol().isEmpty() ? dto.getProtocol() : "tls");
        group.setDirectForwardMode(DeviceGroup.resolveDirectForwardMode(group.getDirection(), dto.getDirectForwardMode()));
        group.setOwnerUserId(userId.longValue());
        group.setSingleTunnelGroupId(dto.getSingleTunnelGroupId());
        group.setRatio(BigDecimal.ONE);
        group.setHideInProbe(0);
        group.setSort(0);
        long now = System.currentTimeMillis();
        group.setCreatedTime(now);
        group.setUpdatedTime(now);
        group.setStatus(1);

        boolean saved = this.save(group);
        if (!saved) {
            nodeService.deleteNode(node.getId());
            return R.err(ERROR_CREATE_FAILED);
        }
        return R.ok(group);
    }

    @Override
    public R listMyDeviceGroups(Integer userId) {
        List<DeviceGroup> groups = this.list(new QueryWrapper<DeviceGroup>()
                .eq("owner_user_id", userId).orderByDesc("created_time"));

        List<Map<String, Object>> result = groups.stream().map(group -> {
            Node node = group.getNodeId() != null ? nodeService.getById(group.getNodeId()) : null;
            Map<String, Object> item = new HashMap<>();
            item.put("id", group.getId());
            item.put("name", group.getName());
            item.put("direction", group.getDirection());
            item.put("protocol", group.getProtocol() == null ? "tls" : group.getProtocol());
            item.put("directForwardMode", group.effectiveDirectForwardMode());
            item.put("singleTunnelGroupId", group.getSingleTunnelGroupId());
            item.put("nodeId", group.getNodeId());
            if (node != null) {
                item.put("entryIp", node.getIp());
                item.put("portSta", node.getPortSta());
                item.put("portEnd", node.getPortEnd());
                item.put("portRanges", node.getPortRanges());
                item.put("status", node.getStatus());
                item.put("usedFlow", nodeTrafficCycleService.usedBytes(node.getId()));
            }
            return item;
        }).collect(Collectors.toList());
        return R.ok(result);
    }

    /**
     * 校验设备组确实属于该用户，返回 null 表示校验通过
     */
    private DeviceGroup findOwnedGroupOrNull(Integer userId, Long groupId) {
        DeviceGroup group = this.getById(groupId);
        if (group == null || group.getOwnerUserId() == null || !group.getOwnerUserId().equals(userId.longValue())) {
            return null;
        }
        return group;
    }

    @Override
    @Transactional
    public R updateUserDeviceGroup(Integer userId, UserDeviceGroupUpdateDto dto) {
        DeviceGroup group = this.getOne(new QueryWrapper<DeviceGroup>()
                .eq("id", dto.getId()).eq("owner_user_id", userId).last("FOR UPDATE"));
        if (group == null) {
            return R.err("设备组不存在或无权限操作");
        }
        if (!validDirectMode(dto.getDirectForwardMode())) {
            return R.err("直接转发策略不正确");
        }
        if (dto.getSingleTunnelGroupId() != null && !singleTunnelGroupService.isOwnedByUser(dto.getSingleTunnelGroupId(), userId)) {
            return R.err("所选单端组不存在或无权限使用");
        }

        if (group.getNodeId() != null) {
            com.admin.common.dto.NodeUpdateDto nodeUpdateDto = new com.admin.common.dto.NodeUpdateDto();
            nodeUpdateDto.setId(group.getNodeId());
            nodeUpdateDto.setName(dto.getName());
            nodeUpdateDto.setIp(dto.getEntryIp());
            nodeUpdateDto.setServerIp(dto.getServerIp());
            nodeUpdateDto.setPortSta(dto.getPortSta() != null ? dto.getPortSta() : 1000);
            nodeUpdateDto.setPortEnd(dto.getPortEnd() != null ? dto.getPortEnd() : 65535);
            nodeUpdateDto.setPortRanges(dto.getPortRanges());
            R nodeResult = nodeService.updateNode(nodeUpdateDto);
            if (nodeResult.getCode() != 0) {
                return nodeResult;
            }
        }

        group.setName(dto.getName());
        if ("outbound".equals(group.getDirection())) {
            group.setProtocol(dto.getProtocol() != null && !dto.getProtocol().isEmpty() ? dto.getProtocol() : "tls");
        }
        int previousMode = Objects.requireNonNullElse(group.getDirectForwardMode(), 1);
        boolean savePolicy = "inbound".equals(group.getDirection()) && dto.getDirectForwardMode() != null;
        if (savePolicy) group.setDirectForwardMode(dto.getDirectForwardMode());
        boolean clearSingleTunnelGroup = group.getSingleTunnelGroupId() != null && dto.getSingleTunnelGroupId() == null;
        group.setSingleTunnelGroupId(dto.getSingleTunnelGroupId());
        group.setUpdatedTime(System.currentTimeMillis());
        boolean result = clearSingleTunnelGroup
                ? this.update(group, Wrappers.<DeviceGroup>lambdaUpdate()
                        .eq(DeviceGroup::getId, group.getId()).set(DeviceGroup::getSingleTunnelGroupId, null))
                : this.updateById(group);
        if (!result) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return R.err(ERROR_UPDATE_FAILED);
        }
        if (savePolicy && queuePolicySync(group, previousMode, ReadOnlyInterceptor.demoActor())) {
            R response = R.ok();
            response.setMsg("设备已保存，正在同步既有转发规则");
            return response;
        }
        return R.ok(SUCCESS_UPDATE_MSG);
    }

    @Override
    @Transactional
    public R deleteUserDeviceGroup(Integer userId, Long id) {
        DeviceGroup group = findOwnedGroupOrNull(userId, id);
        if (group == null) {
            return R.err("设备组不存在或无权限操作");
        }
        return doDeleteGroup(group);
    }

    @Override
    public R getMyInstallCommand(Integer userId, Long groupId) {
        DeviceGroup group = findOwnedGroupOrNull(userId, groupId);
        if (group == null || group.getNodeId() == null) {
            return R.err("设备组不存在或无权限操作");
        }
        return nodeService.getInstallCommand(group.getNodeId());
    }

    @Override
    public R clearDeviceGroupFlow(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            return R.err(400, "请选择要清空流量的设备");
        }
        Set<Long> groupIds = new LinkedHashSet<>(ids);
        List<DeviceGroup> groups = this.listByIds(groupIds);
        if (groups.size() != groupIds.size()) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }
        // 只清零直接绑定的物理节点，不展开链式出口、故障转移组或关联的转发规则。
        Set<Long> nodeIds = groups.stream()
                .filter(group -> !"chain".equals(group.getDirection()))
                .map(DeviceGroup::getNodeId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (nodeIds.isEmpty()) {
            return R.err("请选择要清空流量的设备");
        }
        return clearNodeFlow(nodeIds);
    }

    @Override
    public R clearMyDeviceFlow(Integer userId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return R.err("请选择要清空流量的设备");
        }
        LinkedHashSet<Long> nodeIds = new LinkedHashSet<>();
        for (Long id : ids) {
            DeviceGroup group = findOwnedGroupOrNull(userId, id);
            if (group == null) {
                return R.err("设备组不存在或无权限操作");
            }
            if (group.getNodeId() != null) {
                nodeIds.add(group.getNodeId());
            }
        }
        return clearNodeFlow(nodeIds);
    }

    private R clearNodeFlow(Set<Long> nodeIds) {
        int failed = 0;
        for (Long nodeId : nodeIds) {
            if (!nodeTrafficCycleService.clear(nodeId)) {
                failed++;
            }
        }
        if (failed == 0) {
            return R.ok();
        }
        return R.err("已重置 " + (nodeIds.size() - failed) + " 台设备，" + failed + " 台设备重置失败");
    }

    @Override
    public R resetMySecret(Integer userId, Long groupId) {
        DeviceGroup group = findOwnedGroupOrNull(userId, groupId);
        if (group == null || group.getNodeId() == null) {
            return R.err("设备组不存在或无权限操作");
        }
        return nodeService.resetSecret(group.getNodeId());
    }

    @Override
    public R batchDeleteDeviceGroup(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return R.err("请选择要删除的设备");
        }

        int successCount = 0;
        String lastError = null;
        for (Long id : ids) {
            R result = this.deleteDeviceGroup(id);
            if (result.getCode() == 0) {
                successCount++;
            } else {
                lastError = result.getMsg();
            }
        }

        if (successCount == ids.size()) {
            return R.ok(SUCCESS_DELETE_MSG);
        }
        if (successCount == 0) {
            return R.err(lastError != null ? lastError : "设备组删除失败");
        }
        return R.ok("成功删除 " + successCount + " / " + ids.size() + " 个设备，其余未能删除：" + lastError);
    }

    @Override
    @Transactional
    public R reorderDeviceGroups(List<Map<String, Object>> groups) {
        if (groups == null || groups.isEmpty()) {
            return R.err("排序数据不能为空");
        }
        Map<Long, Integer> order = new TreeMap<>();
        try {
            for (Map<String, Object> item : groups) {
                if (item == null) {
                    return R.err("排序数据格式不正确");
                }
                long id = Long.parseLong(String.valueOf(item.get("id")));
                int sort = Integer.parseInt(String.valueOf(item.get("sort")));
                if (id <= 0 || sort < 0 || order.putIfAbsent(id, sort) != null) {
                    return R.err("排序数据包含无效或重复的设备组");
                }
            }
        } catch (NumberFormatException e) {
            return R.err("排序数据格式不正确");
        }
        List<DeviceGroup> selected = this.list(new QueryWrapper<DeviceGroup>().select("id", "sort")
                .in("id", order.keySet()).orderByAsc("id").last("FOR UPDATE"));
        if (selected.size() != order.size()) {
            return R.err("部分设备组已不存在，请刷新后重试");
        }
        for (DeviceGroup group : selected) {
            Integer sort = order.get(group.getId());
            if (!Objects.equals(group.getSort(), sort) && !this.update(Wrappers.<DeviceGroup>lambdaUpdate()
                    .eq(DeviceGroup::getId, group.getId()).set(DeviceGroup::getSort, sort))) {
                throw new IllegalStateException("设备组排序更新失败");
            }
        }
        WebSocketServer.broadcastAfterCommit("{\"type\":\"deviceGroupOrderChanged\"}");
        return R.ok("排序更新成功");
    }

    @Override
    @Transactional
    public R updateOfflineConfig(List<Map<String, Object>> groups) {
        if (groups == null || groups.isEmpty()) {
            return R.ok("离线通知配置保存成功");
        }

        for (Map<String, Object> item : groups) {
            Long id = Long.valueOf(item.get("id").toString());
            boolean updated = this.update(Wrappers.<DeviceGroup>lambdaUpdate()
                    .eq(DeviceGroup::getId, id)
                    .set(DeviceGroup::getOfflineGraceEnabled, Boolean.TRUE.equals(item.get("offlineGraceEnabled")) ? 1 : 0)
                    .set(DeviceGroup::getOfflineGraceSeconds, parseNullableInt(item.get("offlineGraceSeconds")))
                    .set(DeviceGroup::getOfflineRetainEnabled, Boolean.TRUE.equals(item.get("offlineRetainEnabled")) ? 1 : 0)
                    .set(DeviceGroup::getOfflineRetainSeconds, parseNullableInt(item.get("offlineRetainSeconds"))));
            if (!updated) {
                throw new IllegalStateException("设备组 #" + id + " 的离线通知配置保存失败");
            }
        }
        WebSocketServer.offlineConfigChangedAfterCommit(true);
        return R.ok("离线通知配置保存成功");
    }

    private Integer parseNullableInt(Object value) {
        if (value == null) return null;
        try {
            return Integer.valueOf(value.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 批量查询一批设备组各自绑定的用户组ID列表
     *
     * @param deviceGroupIds 设备组ID列表
     * @return 设备组ID -> 用户组ID列表
     */
    private Map<Long, List<Long>> loadUserGroupIds(List<Long> deviceGroupIds) {
        if (deviceGroupIds == null || deviceGroupIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<DeviceGroupUserGroupRelation> relations = userGroupRelationMapper.selectList(
                new QueryWrapper<DeviceGroupUserGroupRelation>().in("device_group_id", deviceGroupIds));
        return relations.stream().collect(Collectors.groupingBy(DeviceGroupUserGroupRelation::getDeviceGroupId,
                Collectors.mapping(DeviceGroupUserGroupRelation::getUserGroupId, Collectors.toList())));
    }

    /**
     * 批量查询并回填设备组列表中每个设备组绑定的用户组ID
     *
     * @param groups 设备组列表
     */
    private void attachUserGroupIds(List<DeviceGroup> groups) {
        if (groups.isEmpty()) {
            return;
        }
        Map<Long, List<Long>> map = loadUserGroupIds(groups.stream().map(DeviceGroup::getId).collect(Collectors.toList()));
        groups.forEach(g -> g.setUserGroupIds(map.getOrDefault(g.getId(), Collections.emptyList())));
    }

    /**
     * 全量覆盖某个设备组绑定的用户组：先清空该设备组的既有关联，再按传入列表重建
     *
     * @param deviceGroupId 设备组ID
     * @param userGroupIds  用户组ID列表（去重后写入，空列表表示对所有人可见）
     */
    private void syncUserGroupRelations(Long deviceGroupId, List<Long> userGroupIds) {
        userGroupRelationMapper.delete(new QueryWrapper<DeviceGroupUserGroupRelation>().eq("device_group_id", deviceGroupId));
        if (userGroupIds == null || userGroupIds.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Long userGroupId : new LinkedHashSet<>(userGroupIds)) {
            DeviceGroupUserGroupRelation relation = new DeviceGroupUserGroupRelation();
            relation.setDeviceGroupId(deviceGroupId);
            relation.setUserGroupId(userGroupId);
            relation.setCreatedTime(now);
            userGroupRelationMapper.insert(relation);
        }
    }

    /** 标记限制出口格式不合法的内部哨兵值（正常结果只会是 null 或纯数字逗号串） */
    private static final String ALLOWED_OUT_INVALID = "!invalid";
    private static final String ERROR_ALLOWED_OUT_FORMAT = "限制出口格式不正确，应为英文逗号分隔的设备组 ID，如 3,5,8";

    private static final String ERROR_IN_USE_AS_FAILOVER = "该设备组仍被其他出口设备组用作故障转移组，请先修改相关出口设备组的故障转移组";

    private static final String ERROR_ALLOWED_IN_FORMAT = "限制入口格式不正确，应为英文逗号分隔的设备组 ID，如 3,5,8";

    /** 出口类设备组（出口、入口＋出口）才会被入口选择，限制入口只对它们有意义 */
    private static boolean isExitDirection(String direction) {
        return "outbound".equals(direction) || "both".equals(direction);
    }

    /**
     * 校验故障转移组：备用出口必须存在、是出口或入口＋出口设备组，且不能是本出口自身
     * （selfId 为空表示新建，尚无 ID）。id 为空表示无。
     */
    private R validateFailoverGroupId(Long id, Long selfId) {
        if (id == null) {
            return R.ok();
        }
        if (selfId != null && selfId.equals(id)) {
            return R.err("故障转移组不能选择本出口自身");
        }
        DeviceGroup target = this.getById(id);
        if (target == null) {
            return R.err("故障转移组选择的设备组不存在");
        }
        if (!isExitDirection(target.getDirection())) {
            return R.err("故障转移组「" + target.getName() + "」不是出口设备组");
        }
        return R.ok();
    }

    /** 入口类设备组（入口、入口＋出口）才会被用来选择出口，限制出口只对它们有意义 */
    private static boolean isEntryDirection(String direction) {
        return "inbound".equals(direction) || "both".equals(direction);
    }

    /**
     * 整理限制出口：去掉空白，空串返回 null（不限制），每段必须是正整数，去重并保留顺序；
     * 格式不对返回 {@link #ALLOWED_OUT_INVALID}，避免存入脏数据后导致无法创建转发规则。
     */
    static String normalizeAllowedOutGroupIds(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        java.util.LinkedHashSet<Long> ids = new java.util.LinkedHashSet<>();
        for (String part : raw.split(",", -1)) {
            String s = part.trim();
            if (!s.matches("\\d{1,18}") || Long.parseLong(s) <= 0) {
                return ALLOWED_OUT_INVALID;
            }
            ids.add(Long.parseLong(s));
        }
        return ids.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private String normalizeDirection(String direction) {
        if ("outbound".equals(direction) || "monitor".equals(direction) || "both".equals(direction) || "chain".equals(direction)) {
            return direction;
        }
        return "inbound";
    }
}
