package com.admin.service.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.core.util.StrUtil;
import com.admin.common.dto.GostDto;
import com.admin.common.dto.NodeDto;
import com.admin.common.dto.NodeSettingsSnapshot;
import com.admin.common.dto.NodeUpdateDto;
import com.admin.common.interceptor.ReadOnlyInterceptor;
import com.admin.common.lang.R;
import com.admin.common.utils.ChainExit;
import com.admin.common.utils.ExitFailover;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.NodeGroupScope;
import com.admin.common.utils.OfflineRetainPolicy;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.DeviceGroup;
import com.admin.entity.DeviceGroupUserGroupRelation;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.NodeGroupRelation;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.mapper.DeviceGroupMapper;
import com.admin.mapper.DeviceGroupUserGroupRelationMapper;
import com.admin.mapper.ForwardMapper;
import com.admin.mapper.NodeGroupRelationMapper;
import com.admin.mapper.NodeMapper;
import com.admin.mapper.TunnelMapper;
import com.admin.mapper.UserMapper;
import com.admin.service.ForwardService;
import com.admin.service.NodeService;
import com.admin.service.TunnelService;
import com.admin.service.TrafficSpoolAliases;
import com.admin.service.ViteConfigService;
import com.admin.service.impl.task.NodeSettingsSyncTaskHandler;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;

/**
 * <p>
 * 节点服务实现类
 * 提供节点的增删改查功能，包括节点创建、更新、删除和查询操作
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@Service
public class NodeServiceImpl extends ServiceImpl<NodeMapper, Node> implements NodeService {

    // ========== 常量定义 ==========
    
    /** 节点默认状态：启用 */
    private static final int NODE_STATUS_ACTIVE = 0;
    
    /** 成功响应消息 */
    private static final String SUCCESS_CREATE_MSG = "节点创建成功";
    private static final String SUCCESS_UPDATE_MSG = "节点更新成功";
    private static final String SUCCESS_DELETE_MSG = "节点删除成功";
    
    /** 错误响应消息 */
    private static final String ERROR_CREATE_MSG = "节点创建失败";
    private static final String ERROR_UPDATE_MSG = "节点更新失败";
    private static final String ERROR_DELETE_MSG = "节点删除失败";
    private static final String ERROR_NODE_NOT_FOUND = "节点不存在";
    static final String ERROR_ADDRESS_REQUIRED = "除仅监控外，设备必须填写服务器 IP / 域名";
    
    /** 隧道使用检查相关消息 */
    private static final String ERROR_IN_NODE_IN_USE = "该节点还有 %d 个隧道作为入口节点在使用，请先删除相关隧道";
    private static final String ERROR_OUT_NODE_IN_USE = "该节点还有 %d 个隧道作为出口节点在使用，请先删除相关隧道";
    
    /** 端口范围验证相关消息 */
    private static final String ERROR_PORT_STA_REQUIRED = "起始端口不能为空";
    private static final String ERROR_PORT_END_REQUIRED = "结束端口不能为空";
    private static final String ERROR_PORT_RANGE_INVALID = "端口必须在1-65535范围内";
    private static final String ERROR_PORT_ORDER_INVALID = "结束端口不能小于起始端口";

    // ========== 依赖注入 ==========
    
    /** 发布版本和该版本 install.sh 的校验值，由发布流程写入镜像 */
    @Value("${RELEASE_TAG:}")
    private String releaseTag;

    @Value("${NODE_INSTALL_SHA256:}")
    private String installScriptSha256;

    @Resource
    private TunnelMapper tunnelMapper;

    @Resource
    private TrafficSpoolAliases trafficSpoolAliases;

    @Resource
    @Lazy
    private NodeSettingsSyncTaskHandler nodeSettingsSyncTaskHandler;

    @Resource
    private DeviceGroupMapper deviceGroupMapper;

    @Resource
    private NodeGroupRelationMapper nodeGroupRelationMapper;

    @Resource
    private NodeGroupScope nodeGroupScope;

    @Resource
    private OfflineRetainPolicy offlineRetainPolicy;

    @Resource
    @Lazy
    private WebSocketServer webSocketServer;

    @Resource
    private com.admin.common.utils.NodeRegionLookup nodeRegionLookup;

    @Resource
    private DeviceGroupUserGroupRelationMapper deviceGroupUserGroupRelationMapper;

    @Resource
    private ForwardMapper forwardMapper;

    @Resource
    private UserMapper userMapper;

    @Resource
    @Lazy
    private TunnelService tunnelService;

    @Resource
    @Lazy
    private ForwardService forwardService;

    @Resource
    ViteConfigService viteConfigService;


    // ========== 公共接口实现 ==========

    /**
     * 创建新节点
     * 
     * @param nodeDto 节点创建数据传输对象
     * @return 创建结果响应
     */
    @Override
    public R createNode(NodeDto nodeDto) {
        Node node = buildNewNode(nodeDto);
        boolean result = this.save(node);
        if (result && nodeDto.getNodeGroupIds() != null) {
            syncNodeGroupRelations(node.getId(), nodeDto.getNodeGroupIds());
            node.setNodeGroupIds(nodeDto.getNodeGroupIds());
        }
        return result ? R.ok(node) : R.err(ERROR_CREATE_MSG);
    }



    /**
     * 获取所有节点列表
     * 注意：返回结果中会隐藏节点密钥信息
     * 
     * @return 包含所有节点的响应对象
     */
    /** 普通用户能看到的节点，与节点列表接口的范围一致 */
    @Override
    public Set<Long> getVisibleNodeIds(Integer userId) {
        User user = userId != null ? userMapper.selectById(userId) : null;
        if (user == null) {
            return Collections.emptySet();
        }

        QueryWrapper<DeviceGroup> groupQuery = new QueryWrapper<DeviceGroup>()
                .eq("hide_in_probe", 0)
                .notInSql("node_id", "SELECT node_id FROM device_group WHERE hide_in_probe = 2 AND node_id IS NOT NULL");
        Long userGroupId = user.getGroupId();
        groupQuery.and(w -> {
            w.and(w2 -> w2.isNull("owner_user_id"));
            w.or().eq("owner_user_id", userId);
        });
        List<DeviceGroup> candidateGroups = deviceGroupMapper.selectList(groupQuery);

        // 管理员建立的设备组（owner_user_id 为空）按其绑定的用户组列表过滤：
        // 未绑定任何用户组表示对所有人可见，否则要求当前用户所在用户组在列表内；
        // 单端隧道设备组（owner_user_id 非空）已经按拥有者过滤过，不受用户组限制
        List<Long> adminGroupIds = candidateGroups.stream()
                .filter(g -> g.getOwnerUserId() == null)
                .map(DeviceGroup::getId)
                .collect(Collectors.toList());
        Map<Long, List<Long>> userGroupIdsByGroup = adminGroupIds.isEmpty() ? Collections.emptyMap()
                : deviceGroupUserGroupRelationMapper.selectList(
                        new QueryWrapper<DeviceGroupUserGroupRelation>().in("device_group_id", adminGroupIds))
                    .stream()
                    .collect(Collectors.groupingBy(DeviceGroupUserGroupRelation::getDeviceGroupId,
                            Collectors.mapping(DeviceGroupUserGroupRelation::getUserGroupId, Collectors.toList())));

        // 用户组设置了可用节点组时，管理员建立的设备组还要求节点在这些节点组里
        Set<Long> allowedNodeGroups = nodeGroupScope.allowedNodeGroups(user);
        Map<Long, Set<Long>> nodeGroupsByNode = allowedNodeGroups == null ? Collections.emptyMap()
                : nodeGroupScope.nodeGroupsOf(candidateGroups.stream().map(DeviceGroup::getNodeId).filter(Objects::nonNull).collect(Collectors.toList()));

        return candidateGroups.stream()
                .filter(g -> {
                    if (g.getOwnerUserId() != null) {
                        return true;
                    }
                    List<Long> allowed = userGroupIdsByGroup.getOrDefault(g.getId(), Collections.emptyList());
                    return (allowed.isEmpty() || (userGroupId != null && allowed.contains(userGroupId)))
                            && NodeGroupScope.nodeAllowed(g.getNodeId(), allowedNodeGroups, nodeGroupsByNode);
                })
                .map(DeviceGroup::getNodeId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    @Override
    public R getAllNodes() {
        Integer roleId = JwtUtil.getRoleIdFromToken();
        boolean isAdmin = roleId != null && roleId == 0;

        List<Node> nodeList;
        if (isAdmin) {
            nodeList = this.list();
        } else {
            Set<Long> visibleNodeIds = getVisibleNodeIds(JwtUtil.getUserIdFromToken());
            nodeList = visibleNodeIds.isEmpty()
                    ? Collections.emptyList()
                    : this.list(new QueryWrapper<Node>().in("id", visibleNodeIds));
        }
        attachNodeGroupIds(nodeList);
        hideNodeSecrets(nodeList);
        for (Node node : nodeList) {
            if (Integer.valueOf(1).equals(node.getStatus()) && !WebSocketServer.hasReportedOnlineNode(node.getId())) {
                node.setStatus(0);
            }
        }
        attachRetainedInfo(nodeList);
        return R.ok(nodeList);
    }

    @Override
    public R getNodeRegions() {
        Integer roleId = JwtUtil.getRoleIdFromToken();
        List<Node> nodeList;
        if (roleId != null && roleId == 0) {
            nodeList = this.list();
        } else {
            Set<Long> visibleNodeIds = getVisibleNodeIds(JwtUtil.getUserIdFromToken());
            nodeList = visibleNodeIds.isEmpty() ? Collections.emptyList() : this.list(new QueryWrapper<Node>().in("id", visibleNodeIds));
        }
        Map<Long, Map<String, String>> regions = nodeRegionLookup.regionsOf(nodeList);
        List<Map<String, Object>> result = new ArrayList<>();
        regions.forEach((id, region) -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("v4", region.get("v4"));
            item.put("v6", region.get("v6"));
            result.add(item);
        });
        return R.ok(result);
    }

    /** 设备离线保留期：离线且还在保留期内的节点带上最后一次上报的状态，节点状态页刷新后也能继续显示 */
    private void attachRetainedInfo(List<Node> nodeList) {
        long now = System.currentTimeMillis();
        for (Node node : nodeList) {
            Long until = node.getStatus() != null && node.getStatus() == 1 ? null
                    : OfflineRetainPolicy.retainedUntil(node, offlineRetainPolicy.retainSeconds(node.getId()), now);
            if (until != null) {
                node.setRetainedInfo(node.getLastInfo());
                node.setRetainedUntil(until);
            }
        }
    }

    /**
     * 更新节点信息
     * 
     * @param nodeUpdateDto 节点更新数据传输对象
     * @return 更新结果响应
     */
    @Override
    @Transactional
    public R updateNode(NodeUpdateDto nodeUpdateDto) {
        // 1. 验证节点是否存在
        Node node = this.getOne(new QueryWrapper<Node>().eq("id", nodeUpdateDto.getId()).last("FOR UPDATE"));
        if (node == null) {
            return R.err(ERROR_NODE_NOT_FOUND);
        }

        // 服务器地址不再由 DTO 强制必填：只有节点下的设备组全部是仅监控时才允许留空
        if (StrUtil.isBlank(nodeUpdateDto.getServerIp())) {
            List<DeviceGroup> groups = deviceGroupMapper.selectList(new QueryWrapper<DeviceGroup>().eq("node_id", node.getId()));
            boolean required = groups.stream().anyMatch(group ->
                    isAddressMissing(group.getDirection(), nodeUpdateDto.getServerIp()));
            if (required) {
                return R.err(ERROR_ADDRESS_REQUIRED);
            }
        }

        //1.1 如果节点在线 且传入更新的 http/tls/socks 任意一项与数据库不一致，则通过 WS 通知节点更新设置
        boolean online = node.getStatus() != null && node.getStatus() == 1;
        Integer newHttp = nodeUpdateDto.getHttp();
        Integer newTls = nodeUpdateDto.getTls();
        Integer newSocks = nodeUpdateDto.getSocks();

        boolean httpChanged = newHttp != null && !newHttp.equals(node.getHttp());
        boolean tlsChanged = newTls != null && !newTls.equals(node.getTls());
        boolean socksChanged = newSocks != null && !newSocks.equals(node.getSocks());
        Integer newSs = nodeUpdateDto.getSs();
        for (Integer value : new Integer[]{newHttp, newTls, newSocks, newSs}) {
            if (value != null && value != 0 && value != 1) {
                return R.err("协议屏蔽设置只能为 0 或 1");
            }
        }
        boolean ssChanged = newSs != null && !newSs.equals(node.getSs());

        // 代理：null 表示不修改；空字符串表示改为直连
        String newProxy = null;
        if (nodeUpdateDto.getProxy() != null) {
            newProxy = nodeUpdateDto.getProxy().trim();
            String proxyError = validateProxy(newProxy);
            if (proxyError != null) {
                return R.err(proxyError);
            }
        }
        boolean proxyChanged = newProxy != null && !newProxy.equals(StrUtil.nullToEmpty(node.getProxy()));
        boolean protocolChanged = httpChanged || tlsChanged || socksChanged || ssChanged;
        if (!online && (protocolChanged || proxyChanged)) {
            return R.err("节点离线，请在节点上线后修改协议屏蔽或代理");
        }
        if (ssChanged && newSs == 1 && !supportsSsBlock(node.getVersion())) {
            return R.err("节点版本过低，请先更新节点后再开启屏蔽 Shadowsocks");
        }
        if (proxyChanged && !supportsProxy(node.getVersion())) {
            return R.err("节点版本过低，请先更新节点后再设置代理");
        }
        if (proxyChanged && protocolChanged && !versionAtLeast(node.getVersion(), 1, 2, 8)) {
            return R.err("同时修改代理和协议屏蔽需要节点 1.2.8 或以上版本");
        }

        Node updateNode = buildUpdateNode(nodeUpdateDto);
        boolean queueSettings = (protocolChanged || proxyChanged) && supportsSettingsRevision(node.getVersion());
        if (queueSettings) {
            updateNode.setSettingsRevision(Math.max(System.currentTimeMillis(),
                    node.getSettingsRevision() == null ? 1L : node.getSettingsRevision() + 1));
        }
        if (!this.updateById(updateNode)) {
            return R.err(ERROR_UPDATE_MSG);
        }

        Long nodeId = node.getId();
        if (nodeUpdateDto.getNodeGroupIds() != null) {
            Set<Long> previousGroups = nodeGroupRelationMapper.selectList(new QueryWrapper<NodeGroupRelation>()
                            .select("node_group_id").eq("node_id", nodeId))
                    .stream().map(NodeGroupRelation::getNodeGroupId).collect(Collectors.toSet());
            Set<Long> nextGroups = new LinkedHashSet<>(nodeUpdateDto.getNodeGroupIds());
            if (!previousGroups.equals(nextGroups)) {
                syncNodeGroupRelations(nodeId, nodeUpdateDto.getNodeGroupIds());
                forwardService.queueNodeScopeSync(nodeId, ReadOnlyInterceptor.demoActor());
                WebSocketServer.broadcastProbeVisibilityAfterCommit();
            }
        }
        if (updateNode.getIp() != null && !Objects.equals(node.getIp(), updateNode.getIp())) {
            updateTunnelAddress(nodeId, "in_node_id", "in_ip", updateNode.getIp());
        }
        if (updateNode.getServerIp() != null && !Objects.equals(node.getServerIp(), updateNode.getServerIp())) {
            List<Long> tunnelIds = updateTunnelAddress(nodeId, "out_node_id", "out_ip", updateNode.getServerIp());
            forwardService.syncForNodeAddressChange(nodeId, tunnelIds);
        }

        if (queueSettings) {
            // Save the desired revision and its retry task together before sending anything to the node.
            nodeSettingsSyncTaskHandler.queueUpdatedSettings(nodeId);
            R response = R.ok();
            response.setMsg("高级配置已保存，等待节点确认同步");
            return response;
        }

        if (protocolChanged || proxyChanged) {
            JSONObject request = new JSONObject();
            if (proxyChanged) {
                request.put("proxy", newProxy);
            }
            if (protocolChanged) {
                request.put("http", newHttp != null ? newHttp : node.getHttp());
                request.put("tls", newTls != null ? newTls : node.getTls());
                request.put("socks", newSocks != null ? newSocks : node.getSocks());
                request.put("ss", newSs != null ? newSs : node.getSs());
            }
            String command = proxyChanged && protocolChanged ? "SetNodeSettings"
                    : proxyChanged ? "SetProxy" : "SetProtocol";
            GostDto result = WebSocketServer.send_msg(nodeId, request, command, proxyChanged ? 15 : 10);
            if (!"OK".equals(result.getMsg())) {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
                return R.err(result.getMsg());
            }
        }

        return R.ok(SUCCESS_UPDATE_MSG);
    }

    private List<Long> updateTunnelAddress(Long nodeId, String nodeColumn, String ipColumn, String ip) {
        List<Long> tunnelIds = tunnelService.list(new QueryWrapper<Tunnel>().select("id").eq(nodeColumn, nodeId))
                .stream().map(Tunnel::getId).collect(Collectors.toList());
        if (!tunnelIds.isEmpty()) {
            boolean updated = tunnelService.update(null, new UpdateWrapper<Tunnel>().in("id", tunnelIds)
                    .eq(nodeColumn, nodeId).set(ipColumn, ip));
            if (!updated && tunnelService.count(new QueryWrapper<Tunnel>().in("id", tunnelIds)
                    .eq(nodeColumn, nodeId).eq(ipColumn, ip)) != tunnelIds.size()) {
                throw new IllegalStateException("隧道地址更新失败");
            }
        }
        return tunnelIds;
    }

    /**
     * 删除节点
     * 删除前会检查是否有隧道正在使用该节点
     * 
     * @param id 节点ID
     * @return 删除结果响应
     */
    @Override
    public R deleteNode(Long id) {
        // 1. 验证节点是否存在
        Node node = this.getById(id);
        if (node == null) {
            return R.err(ERROR_NODE_NOT_FOUND);
        }

        // 2. 检查节点使用情况
        R usageCheckResult = checkNodeUsage(id);
        if (usageCheckResult.getCode() != 0) {
            return usageCheckResult;
        }

        // 3. 执行删除操作
        boolean result = this.removeById(id);
        if (result) {
            nodeGroupRelationMapper.delete(new QueryWrapper<NodeGroupRelation>().eq("node_id", id));
        }
        return result ? R.ok(SUCCESS_DELETE_MSG) : R.err(ERROR_DELETE_MSG);
    }

    /**
     * 根据ID获取节点信息
     * 
     * @param id 节点ID
     * @return 节点对象
     * @throws RuntimeException 当节点不存在时抛出异常
     */
    @Override
    public Node getNodeById(Long id) {
        Node node = this.getById(id);
        if (node == null) {
            throw new RuntimeException(ERROR_NODE_NOT_FOUND);
        }
        return node;
    }

    // ========== 私有辅助方法 ==========

    /**
     * 构建新节点对象
     * 
     * @param nodeDto 节点创建DTO
     * @return 构建完成的节点对象
     */
    private Node buildNewNode(NodeDto nodeDto) {
        Node node = new Node();
        BeanUtils.copyProperties(nodeDto, node);
        // 仅监控设备没有地址；server_ip 列不允许 NULL，统一存空字符串
        node.setServerIp(StrUtil.nullToEmpty(node.getServerIp()));
        node.setIp(StrUtil.nullToEmpty(resolveEntryIp(node.getIp(), node.getServerIp())));
        
        // 验证端口范围
        validatePortRange(node.getPortSta(), node.getPortEnd());
        
        // 设置默认属性
        node.setSecret(IdUtil.simpleUUID());
        node.setStatus(NODE_STATUS_ACTIVE);
        
        // 设置时间戳
        long currentTime = System.currentTimeMillis();
        node.setCreatedTime(currentTime);
        node.setUpdatedTime(currentTime);
        
        return node;
    }

    /** 除仅监控外，设备组所在节点都必须有服务器地址；direction 为空的旧数据按入口处理 */
    static boolean isAddressMissing(String direction, String serverIp) {
        return !"monitor".equals(direction) && StrUtil.isBlank(serverIp);
    }

    /** 连接地址留空时默认使用服务器地址 */
    static String resolveEntryIp(String ip, String serverIp) {
        return StrUtil.isBlank(ip) ? serverIp : ip;
    }

    /**
     * 构建节点更新对象
     * 
     * @param nodeUpdateDto 节点更新DTO
     * @return 构建完成的更新对象
     */
    private Node buildUpdateNode(NodeUpdateDto nodeUpdateDto) {
        Node node = new Node();
        node.setId(nodeUpdateDto.getId());
        node.setName(nodeUpdateDto.getName());
        node.setIp(resolveEntryIp(nodeUpdateDto.getIp(), nodeUpdateDto.getServerIp()));
        node.setServerIp(nodeUpdateDto.getServerIp());
        node.setPortSta(nodeUpdateDto.getPortSta());
        node.setPortEnd(nodeUpdateDto.getPortEnd());
        node.setHttp(nodeUpdateDto.getHttp());
        node.setTls(nodeUpdateDto.getTls());
        node.setSocks(nodeUpdateDto.getSocks());
        node.setSs(nodeUpdateDto.getSs());
        node.setProxy(nodeUpdateDto.getProxy() == null ? null : nodeUpdateDto.getProxy().trim());
        // 验证端口范围
        validatePortRange(node.getPortSta(), node.getPortEnd());
        
        node.setUpdatedTime(System.currentTimeMillis());
        return node;
    }

    @Override
    public R getNodeConfig(Long id) {
        Node node = this.getById(id);
        if (node == null) {
            return R.err(ERROR_NODE_NOT_FOUND);
        }
        attachNodeGroupIds(Collections.singletonList(node));

        List<DeviceGroup> groups = deviceGroupMapper.selectList(new QueryWrapper<DeviceGroup>().eq("node_id", id).orderByAsc("sort"));
        List<Long> groupIds = groups.stream().map(DeviceGroup::getId).collect(Collectors.toList());
        Map<Long, List<Long>> userGroupIds = Collections.emptyMap();
        List<Forward> forwards = Collections.emptyList();
        if (!groupIds.isEmpty()) {
            userGroupIds = deviceGroupUserGroupRelationMapper.selectList(
                            new QueryWrapper<DeviceGroupUserGroupRelation>().in("device_group_id", groupIds)).stream()
                    .collect(Collectors.groupingBy(DeviceGroupUserGroupRelation::getDeviceGroupId,
                            Collectors.mapping(DeviceGroupUserGroupRelation::getUserGroupId, Collectors.toList())));
            forwards = forwardMapper.selectList(new QueryWrapper<Forward>()
                    .in("in_device_group_id", groupIds).or().in("out_device_group_id", groupIds));
        }
        return R.ok(buildNodeConfig(node, groups, userGroupIds, forwards));
    }

    /** 组装节点配置；只挑选要展示的字段，节点密钥不会出现在结果里 */
    static Map<String, Object> buildNodeConfig(Node node, List<DeviceGroup> groups, Map<Long, List<Long>> userGroupIds, List<Forward> forwards) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("id", node.getId());
        config.put("name", node.getName());
        config.put("status", node.getStatus());
        config.put("version", node.getVersion());
        config.put("serverIp", node.getServerIp());
        config.put("ip", node.getIp());
        config.put("portSta", node.getPortSta());
        config.put("portEnd", node.getPortEnd());
        config.put("http", node.getHttp());
        config.put("tls", node.getTls());
        config.put("socks", node.getSocks());
        config.put("ss", node.getSs());
        config.put("nodeGroupIds", node.getNodeGroupIds());
        config.put("deviceGroups", groups.stream().map(group -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", group.getId());
            item.put("name", group.getName());
            item.put("direction", group.getDirection());
            // 协议只对出口生效，入口和仅监控存的默认值没有意义，返回 null 避免误解
            boolean hasOutbound = "outbound".equals(group.getDirection()) || "both".equals(group.getDirection());
            item.put("protocol", hasOutbound ? group.getProtocol() : null);
            item.put("ratio", group.getRatio());
            item.put("hideInProbe", group.getHideInProbe());
            item.put("remark", group.getRemark());
            // 设备组原来单独保存的 JSON 配置（config）已不再使用：高级编辑改为直接编辑设备组本身的设置
            item.put("userGroupIds", userGroupIds.getOrDefault(group.getId(), Collections.emptyList()));
            return item;
        }).collect(Collectors.toList()));
        config.put("rules", forwards.stream().map(forward -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", forward.getId());
            item.put("name", forward.getName());
            item.put("userId", forward.getUserId());
            item.put("status", forward.getStatus());
            item.put("inPort", forward.getInPort());
            item.put("remoteAddr", forward.getRemoteAddr());
            item.put("inDeviceGroupId", forward.getInDeviceGroupId());
            item.put("outDeviceGroupId", forward.getOutDeviceGroupId());
            return item;
        }).collect(Collectors.toList()));
        return config;
    }

    /**
     * 隐藏节点列表中的密钥信息
     *
     * @param nodeList 节点列表
     */
    private void hideNodeSecrets(List<Node> nodeList) {
        nodeList.forEach(node -> node.setSecret(null));
    }

    /**
     * 批量查询并回填节点列表中每个节点所属的节点组ID
     *
     * @param nodeList 节点列表
     */
    private void attachNodeGroupIds(List<Node> nodeList) {
        if (nodeList.isEmpty()) {
            return;
        }
        List<Long> nodeIds = nodeList.stream().map(Node::getId).collect(Collectors.toList());
        List<NodeGroupRelation> relations = nodeGroupRelationMapper.selectList(
                new QueryWrapper<NodeGroupRelation>().in("node_id", nodeIds));
        Map<Long, List<Long>> nodeIdToGroupIds = relations.stream()
                .collect(Collectors.groupingBy(NodeGroupRelation::getNodeId,
                        Collectors.mapping(NodeGroupRelation::getNodeGroupId, Collectors.toList())));
        nodeList.forEach(node -> node.setNodeGroupIds(nodeIdToGroupIds.getOrDefault(node.getId(), Collections.emptyList())));
    }

    /**
     * 全量覆盖某个节点所属的节点组：先清空该节点的既有关联，再按传入列表重建
     *
     * @param nodeId       节点ID
     * @param nodeGroupIds 节点组ID列表（去重后写入，空列表表示清空归属）
     */
    private void syncNodeGroupRelations(Long nodeId, List<Long> nodeGroupIds) {
        nodeGroupRelationMapper.delete(new QueryWrapper<NodeGroupRelation>().eq("node_id", nodeId));
        if (nodeGroupIds == null || nodeGroupIds.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Long groupId : new java.util.LinkedHashSet<>(nodeGroupIds)) {
            NodeGroupRelation relation = new NodeGroupRelation();
            relation.setNodeGroupId(groupId);
            relation.setNodeId(nodeId);
            relation.setCreatedTime(now);
            nodeGroupRelationMapper.insert(relation);
        }
    }


    /**
     * 检查节点使用情况
     * 验证是否有隧道正在使用该节点作为入口或出口节点
     * 
     * @param nodeId 节点ID
     * @return 检查结果响应
     */
    private R checkNodeUsage(Long nodeId) {
        // 检查入口节点使用情况
        R inNodeCheckResult = checkInNodeUsage(nodeId);
        if (inNodeCheckResult.getCode() != 0) {
            return inNodeCheckResult;
        }

        R outNodeCheckResult = checkOutNodeUsage(nodeId);
        if (outNodeCheckResult.getCode() != 0) {
            return outNodeCheckResult;
        }

        // Keep the old relay reachable until queued route changes have released its listeners.
        List<Forward> deployedRoutes = forwardMapper.selectList(new QueryWrapper<Forward>()
                .select("backup_out_node_ids", "chain_hops").isNull("tunnel_id")
                .and(route -> route.isNotNull("backup_out_node_ids").or().isNotNull("chain_hops")));
        boolean isDeployedRelay = deployedRoutes.stream().anyMatch(rule ->
                ExitFailover.parse(rule.getBackupOutNodeIds()).contains(nodeId)
                        || ChainExit.nodeIds(ChainExit.parse(rule.getChainHops())).contains(nodeId));
        return isDeployedRelay ? R.err("节点仍被已部署的备用出口或链式转发使用，请等待路径同步完成") : R.ok();
    }

    /**
     * 检查节点作为入口节点的使用情况
     * 
     * @param nodeId 节点ID
     * @return 检查结果响应
     */
    private R checkInNodeUsage(Long nodeId) {
        QueryWrapper<Tunnel> query = new QueryWrapper<>();
        query.eq("in_node_id", nodeId);
        
        long tunnelCount = tunnelMapper.selectCount(query);
        if (tunnelCount > 0) {
            String errorMsg = String.format(ERROR_IN_NODE_IN_USE, tunnelCount);
            return R.err(errorMsg);
        }
        
        return R.ok();
    }

    /**
     * 检查节点作为出口节点的使用情况
     * 
     * @param nodeId 节点ID
     * @return 检查结果响应
     */
    private R checkOutNodeUsage(Long nodeId) {
        QueryWrapper<Tunnel> query = new QueryWrapper<>();
        query.eq("out_node_id", nodeId);
        
        long tunnelCount = tunnelMapper.selectCount(query);
        if (tunnelCount > 0) {
            String errorMsg = String.format(ERROR_OUT_NODE_IN_USE, tunnelCount);
            return R.err(errorMsg);
        }
        
        return R.ok();
    }

    /**
     * 获取节点安装命令
     * 根据节点信息生成对应的安装命令
     * 
     * @param id 节点ID
     * @return 包含安装命令的响应对象
     */
    @Override
    public R getInstallCommand(Long id) {
        // 1. 验证节点是否存在
        Node node = this.getById(id);
        if (node == null) {
            return R.err(ERROR_NODE_NOT_FOUND);
        }

        // 2. 构建安装命令
        return buildInstallCommand(node);
    }

    /**
     * 重置节点密钥
     * 生成新的节点密钥并返回最新的安装信息
     *
     * @param id 节点ID
     * @return 包含新安装命令的响应对象
     */
    @Override
    @Transactional
    public R resetSecret(Long id) {
        Node node = this.getById(id);
        if (node == null) {
            return R.err(ERROR_NODE_NOT_FOUND);
        }

        String previousSecret = node.getSecret();
        node.setSecret(IdUtil.simpleUUID());
        R installCommand = buildInstallCommand(node, previousSecret);
        if (installCommand.getCode() != 0) {
            return installCommand;
        }
        boolean saved = this.update(null, new UpdateWrapper<Node>().eq("id", id).eq("secret", previousSecret)
                .set("secret", node.getSecret()).set("updated_time", System.currentTimeMillis()));
        if (!saved) {
            return R.err("节点 Token 重置失败，请重试");
        }

        JSONObject connection = (JSONObject) installCommand.getData();
        trafficSpoolAliases.remember(id, connection.getString("addr"), previousSecret);
        trafficSpoolAliases.rememberPreviousToken(id, previousSecret);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                webSocketServer.revokeNodeSession(id, previousSecret);
            }
        });
        return installCommand;
    }

    /** 这两个值会被拼进管理员复制执行的 shell 命令，格式不对就当作没有 */
    static boolean isValidInstallPin(String tag, String sha256) {
        return tag != null && tag.matches("[A-Za-z0-9._-]+") && sha256 != null && sha256.matches("[0-9a-f]{64}");
    }

    /**
     * 构建节点安装命令
     *
     * @param node 节点对象
     * @return 格式化的安装命令
     */
    private R buildInstallCommand(Node node) {
        return buildInstallCommand(node, null);
    }

    private R buildInstallCommand(Node node, String previousSecret) {
        // 面板后端地址：站点设置里手动填写了就用填写的（面板套了 CDN 或节点需要走其他地址时用）；
        // 没填则自动识别为管理员当前访问面板的地址
        ViteConfig viteConfig = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "ip"));
        String serverAddr = (viteConfig != null && StrUtil.isNotBlank(viteConfig.getValue()))
                ? viteConfig.getValue().trim()
                : detectPanelAddress();
        if (StrUtil.isBlank(serverAddr)) return R.err("无法自动识别面板地址，请先前往站点设置填写面板后端地址");

        // 处理服务器地址，如果是IPv6需要添加方括号
        String processedServerAddr = processServerAddress(serverAddr);

        // 发布包与脚本使用同一版本；没有发布版本的开发环境沿用 latest。
        boolean verified = isValidInstallPin(releaseTag, installScriptSha256);
        String releaseBase = "https://github.com/wyusgw/flux-panel/releases/"
                + (verified ? "download/" + releaseTag : "latest/download");
        String scriptUrl = releaseBase + "/install.sh";
        // 自动探测路线：依次尝试多个加速镜像下载安装脚本，全部失败则回退到 GitHub 原始地址，
        // 适合大陆网络访问 GitHub 受限的服务器
        String[] mirrorPrefixes = {
                "https://ghfast.top/",
                "https://gh-proxy.com/",
                "https://ghproxy.net/"
        };
        // 脚本可能来自第三方加速镜像，面板命令是唯一可信的起点：校验不通过就不会执行脚本
        String verifyScript = verified ? "echo \"" + installScriptSha256 + "  ./install.sh\" | sha256sum -c - && " : "";
        NodeSettingsSnapshot settings = NodeSettingsSnapshot.from(node);
        String installSettings = "GOST_INSTALL_SETTINGS=" + settings.revision() + "," + settings.http()
                + "," + settings.tls() + "," + settings.socks() + "," + settings.ss();
        String chmodAndRun = verifyScript + "chmod +x ./install.sh && " + installSettings + " ./install.sh"
                + " -a " + processedServerAddr   // 服务器地址
                + " -s " + node.getSecret();     // 节点密钥
        Set<String> previousTokens = new LinkedHashSet<>(trafficSpoolAliases.previousTokens(node.getId()));
        if (previousSecret != null) {
            previousTokens.add(TrafficSpoolAliases.fingerprint(previousSecret));
        }
        String rotation = previousTokens.isEmpty() ? "" : " -r " + String.join(",", previousTokens);
        chmodAndRun += rotation;
        boolean hasProxy = StrUtil.isNotBlank(node.getProxy()) && validateProxy(node.getProxy().trim()) == null;
        if (hasProxy) {
            chmodAndRun += " -p \"" + node.getProxy().trim() + "\"";   // 节点连接面板的 SOCKS5 代理
        }

        StringBuilder candidateUrls = new StringBuilder();
        for (String prefix : mirrorPrefixes) {
            candidateUrls.append("\"").append(prefix).append(scriptUrl).append("\" ");
        }
        candidateUrls.append("\"").append(scriptUrl).append("\"");
        String commandAuto = "(for u in " + candidateUrls
                + "; do curl -fsSL \"$u\" -o ./install.sh && break; done) && " + chmodAndRun;
        String commandOverseas = "curl -L " + scriptUrl + " -o ./install.sh && " + chmodAndRun;

        JSONObject result = new JSONObject();
        result.put("commandAuto", commandAuto);
        result.put("commandOverseas", commandOverseas);
        result.put("addr", processedServerAddr);
        result.put("secret", node.getSecret());

        JSONObject downloadUrls = new JSONObject();
        downloadUrls.put("offlineAmd64", releaseBase + "/flux-panel-offline-amd64.zip");
        downloadUrls.put("offlineArm64", releaseBase + "/flux-panel-offline-arm64.zip");
        downloadUrls.put("offlineScript", releaseBase + "/offline.sh");
        result.put("downloadUrls", downloadUrls);

        String offlineArgs = " -a \"" + processedServerAddr + "\" -s \"" + node.getSecret() + "\""
                + rotation + (hasProxy ? " -p \"" + node.getProxy().trim() + "\"" : "");
        result.put("offlineCommand", buildOfflineCommand(installSettings, offlineArgs));

        return R.ok(result);
    }

    private static String buildOfflineCommand(String installSettings, String arguments) {
        return """
                (
                  bundle=offline.zip
                  if [ ! -f "$bundle" ]; then
                    case "$(uname -m)" in
                      x86_64|amd64) bundle=flux-panel-offline-amd64.zip ;;
                      aarch64|arm64) bundle=flux-panel-offline-arm64.zip ;;
                      *) echo "当前机器架构没有对应的离线包" >&2; exit 1 ;;
                    esac
                  fi
                  [ -f "$bundle" ] || { echo "未找到离线包：$bundle" >&2; exit 1; }
                  workdir=$(mktemp -d "${TMPDIR:-/tmp}/flux-panel-offline.XXXXXX") || exit 1
                  trap 'rm -rf -- "$workdir"' EXIT
                  unzip -q "$bundle" -d "$workdir" || exit 1
                  if [ ! -f "$workdir/offline.sh" ]; then
                    [ -f ./offline.sh ] || { echo "离线包缺少 offline.sh，请单独下载并放到离线包旁边" >&2; exit 1; }
                    cp ./offline.sh "$workdir/offline.sh" || exit 1
                  fi
                  %s bash "$workdir/offline.sh"%s
                )
                """.formatted(installSettings, arguments).stripTrailing();
    }

    /** 面板地址只允许主机名、IP（含 IPv6 方括号）、冒号和端口，其余字符一律拒绝，避免拼进安装命令后被当成 shell 语法 */
    private static final java.util.regex.Pattern PANEL_ADDR_PATTERN = java.util.regex.Pattern.compile("^[A-Za-z0-9.\\-:\\[\\]]{1,255}$");

    /**
     * 自动识别面板地址：优先取前端随请求带来的访问地址（X-Panel-Addr，浏览器地址栏里的 主机:端口），
     * 其次取反向代理转发的 X-Forwarded-Host，最后取请求的 Host；识别不出或格式不合法返回 null
     */
    private String detectPanelAddress() {
        try {
            org.springframework.web.context.request.RequestAttributes attributes =
                    org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (!(attributes instanceof org.springframework.web.context.request.ServletRequestAttributes)) {
                return null;
            }
            javax.servlet.http.HttpServletRequest request =
                    ((org.springframework.web.context.request.ServletRequestAttributes) attributes).getRequest();
            for (String header : new String[]{"X-Panel-Addr", "X-Forwarded-Host", "Host"}) {
                String value = request.getHeader(header);
                if (StrUtil.isBlank(value)) {
                    continue;
                }
                // 多级代理时 X-Forwarded-Host 可能是逗号分隔的列表，取第一个
                value = value.split(",")[0].trim();
                if (PANEL_ADDR_PATTERN.matcher(value).matches()) {
                    return value;
                }
            }
        } catch (Exception e) {
            log.warn("自动识别面板地址失败: " + e.getMessage());
        }
        return null;
    }

    /**
     * 处理服务器地址，确保IPv6地址被方括号包裹
     * 
     * @param serverAddr 原始服务器地址，格式可能为 host:port
     * @return 处理后的服务器地址
     */
    private String processServerAddress(String serverAddr) {
        if (StrUtil.isBlank(serverAddr)) {
            return serverAddr;
        }
        
        // 如果已经被方括号包裹，直接返回
        if (serverAddr.startsWith("[")) {
            return serverAddr;
        }
        
        // 查找最后一个冒号，分离主机和端口
        int lastColonIndex = serverAddr.lastIndexOf(':');
        if (lastColonIndex == -1) {
            // 没有端口号，直接检查是否需要包裹
            return isIPv6Address(serverAddr) ? "[" + serverAddr + "]" : serverAddr;
        }
        
        String host = serverAddr.substring(0, lastColonIndex);
        String port = serverAddr.substring(lastColonIndex);
        
        // 检查主机部分是否为IPv6地址
        if (isIPv6Address(host)) {
            return "[" + host + "]" + port;
        }
        
        return serverAddr;
    }

    /**
     * 判断是否为IPv6地址
     * 
     * @param address 地址字符串（不包含端口号）
     * @return 是否为IPv6地址
     */
    private boolean isIPv6Address(String address) {
        // IPv6地址包含多个冒号，至少2个
        if (!address.contains(":")) {
            return false;
        }
        
        // 计算冒号数量，IPv6地址至少有2个冒号
        long colonCount = address.chars().filter(ch -> ch == ':').count();
        return colonCount >= 2;
    }

    /**
     * 验证端口范围的有效性
     * 
     * @param portSta 起始端口
     * @param portEnd 结束端口
     * @throws RuntimeException 当端口范围无效时抛出异常
     */
    private void validatePortRange(Integer portSta, Integer portEnd) {
        // 检查起始端口是否为空
        if (portSta == null) {
            throw new RuntimeException(ERROR_PORT_STA_REQUIRED);
        }
        
        // 检查结束端口是否为空
        if (portEnd == null) {
            throw new RuntimeException(ERROR_PORT_END_REQUIRED);
        }
        
        // 检查端口范围是否在有效区间内
        if (portSta < 1 || portSta > 65535 || portEnd < 1 || portEnd > 65535) {
            throw new RuntimeException(ERROR_PORT_RANGE_INVALID);
        }
        
        // 检查端口顺序是否正确
        if (portEnd < portSta) {
            throw new RuntimeException(ERROR_PORT_ORDER_INVALID);
        }
    }


    /** 节点程序从 1.2.5 开始支持屏蔽 Shadowsocks */
    static boolean supportsSsBlock(String version) {
        return versionAtLeast(version, 1, 2, 5);
    }

    /** 1.2.6 起节点支持 SetProxy 命令 */
    static boolean supportsProxy(String version) {
        return versionAtLeast(version, 1, 2, 6);
    }

    public static boolean supportsSettingsRevision(String version) {
        return versionAtLeast(version, 1, 2, 9);
    }

    static boolean supportsUdpSourceInOut(String version) {
        return versionAtLeast(version, 1, 2, 7);
    }

    static boolean supportsRequiredProxyHeader(String version) {
        return versionAtLeast(version, 1, 2, 9);
    }

    static boolean supportsUdpProxyProtocol(String version) {
        return versionAtLeast(version, 1, 2, 9);
    }

    /** 代理地址会拼进管理员复制执行的 shell 命令，只允许 socks5 和 ssh 且字符严格受限；返回错误信息，合法（含空）返回 null */
    public static String validateProxy(String proxy) {
        if (proxy == null || proxy.isEmpty()) {
            return null;
        }
        if (proxy.length() > 300 || !PROXY_PATTERN.matcher(proxy).matches()) {
            return "代理地址格式不正确，应为 socks5://[用户名:密码@]主机:端口 或 ssh://用户名:密码@主机[:端口]，用户名和密码中的特殊字符需要先做 URL 编码";
        }
        return null;
    }

    private static final String PROXY_HOST = "(\\[[0-9A-Fa-f:.]+\\]|[A-Za-z0-9.\\-]+)";
    private static final String PROXY_CRED = "[A-Za-z0-9._~%\\-]";
    private static final java.util.regex.Pattern PROXY_PATTERN = java.util.regex.Pattern.compile(
            "^(socks5h?://(" + PROXY_CRED + "*:" + PROXY_CRED + "*@)?" + PROXY_HOST + ":[0-9]{1,5}"
                    + "|ssh://" + PROXY_CRED + "+:" + PROXY_CRED + "+@" + PROXY_HOST + "(:[0-9]{1,5})?)$");

    private static boolean versionAtLeast(String version, int... minimum) {
        if (version == null) {
            return false;
        }
        String[] parts = version.trim().split("\\.");
        try {
            for (int i = 0; i < minimum.length; i++) {
                int part = i < parts.length ? Integer.parseInt(parts[i]) : 0;
                if (part != minimum[i]) {
                    return part > minimum[i];
                }
            }
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
