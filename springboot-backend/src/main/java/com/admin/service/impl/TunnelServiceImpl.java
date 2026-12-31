package com.admin.service.impl;

import cn.hutool.core.util.StrUtil;
import com.admin.common.dto.*;

import com.admin.common.lang.R;
import com.admin.common.utils.FluxNodeUtil;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.TcpPingDiagnosisUtil;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.entity.UserTunnel;
import com.admin.mapper.TunnelMapper;
import com.admin.mapper.UserTunnelMapper;
import com.admin.service.FlowBillingHistory;
import com.admin.service.ForwardService;
import com.admin.service.NodeService;
import com.admin.service.TunnelService;
import com.admin.service.UserTunnelService;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.Data;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.stream.Collectors;

/**
 * <p>
 * 隧道服务实现类
 * 提供隧道的增删改查功能，包括隧道创建、删除和用户权限管理
 * 支持端口转发和隧道转发两种模式
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@Service
public class TunnelServiceImpl extends ServiceImpl<TunnelMapper, Tunnel> implements TunnelService {

    // ========== 常量定义 ==========
    
    /** 隧道类型常量 */
    private static final int TUNNEL_TYPE_PORT_FORWARD = 1;  // 端口转发
    private static final int TUNNEL_TYPE_TUNNEL_FORWARD = 2; // 隧道转发
    
    /** 隧道状态常量 */
    private static final int TUNNEL_STATUS_ACTIVE = 1;      // 启用状态
    
    /** 用户角色常量 */
    private static final int ADMIN_ROLE_ID = 0;             // 管理员角色ID
    
    /** 成功响应消息 */
    private static final String SUCCESS_CREATE_MSG = "隧道创建成功";
    private static final String SUCCESS_DELETE_MSG = "隧道删除成功";
    
    /** 错误响应消息 */
    private static final String ERROR_CREATE_MSG = "隧道创建失败";
    private static final String ERROR_DELETE_MSG = "隧道删除失败";
    private static final String ERROR_TUNNEL_NOT_FOUND = "隧道不存在";
    private static final String ERROR_TUNNEL_NAME_EXISTS = "隧道名称已存在";
    private static final String ERROR_IN_NODE_NOT_FOUND = "入口节点不存在";
    private static final String ERROR_OUT_NODE_NOT_FOUND = "出口节点不存在";
    private static final String ERROR_OUT_NODE_REQUIRED = "出口节点不能为空";
    private static final String ERROR_OUT_PORT_REQUIRED = "出口端口不能为空";
    private static final String ERROR_SAME_NODE_NOT_ALLOWED = "隧道转发模式下，入口和出口不能是同一个节点";
    private static final String ERROR_IN_PORT_RANGE_INVALID = "入口端口开始不能大于结束端口";
    private static final String ERROR_OUT_PORT_RANGE_INVALID = "出口端口开始不能大于结束端口";
    private static final String ERROR_NO_AVAILABLE_TUNNELS = "暂无可用隧道";
    
    /** 使用检查相关消息 */
    private static final String ERROR_FORWARDS_IN_USE = "该隧道还有 %d 个转发在使用，请先删除相关转发";
    private static final String ERROR_USER_PERMISSIONS_IN_USE = "该隧道还有 %d 个用户权限关联，请先取消用户权限分配";

    // ========== 依赖注入 ==========
    
    @Resource
    FlowBillingHistory flowBillingHistory;

    @Resource
    UserTunnelMapper userTunnelMapper;

    @Resource
    NodeService nodeService;
    
    @Resource
    ForwardService forwardService;
    
    @Resource
    UserTunnelService userTunnelService;

    // ========== 公共接口实现 ==========

    /**
     * 创建隧道
     * 支持端口转发和隧道转发两种模式
     * 
     * @param tunnelDto 隧道创建数据传输对象
     * @return 创建结果响应
     */
    @Override
    public R createTunnel(TunnelDto tunnelDto) {
        // 1. 验证隧道名称唯一性
        R nameValidationResult = validateTunnelNameUniqueness(tunnelDto.getName());
        if (nameValidationResult.getCode() != 0) {
            return nameValidationResult;
        }

        // 2. 验证隧道转发类型的必要参数
        if (tunnelDto.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            R tunnelForwardValidationResult = validateTunnelForwardCreate(tunnelDto);
            if (tunnelForwardValidationResult.getCode() != 0) {
                return tunnelForwardValidationResult;
            }
        }

        // 创建隧道只保存配置，入口、出口设备可以离线。
        Node inNode = nodeService.getById(tunnelDto.getInNodeId());
        if (inNode == null) {
            return R.err(ERROR_IN_NODE_NOT_FOUND);
        }

        // 4. 构建隧道实体
        Tunnel tunnel = buildTunnelEntity(tunnelDto, inNode);
        try {
            tunnel.setTcpListenAddr(FluxNodeUtil.normalizeListenHost(StringUtils.defaultIfBlank(tunnelDto.getTcpListenAddr(), "0.0.0.0")));
            tunnel.setUdpListenAddr(FluxNodeUtil.normalizeListenHost(StringUtils.defaultIfBlank(tunnelDto.getUdpListenAddr(), "0.0.0.0")));
        } catch (IllegalArgumentException e) {
            return R.err(e.getMessage());
        }

        // 5. 根据隧道类型设置出口参数
        R outNodeSetupResult = setupOutNodeParameters(tunnel, tunnelDto, inNode.serverAddress());
        if (outNodeSetupResult.getCode() != 0) {
            return outNodeSetupResult;
        }

        // 6. 设置默认属性并保存
        setDefaultTunnelProperties(tunnel);
        boolean result = this.save(tunnel);
        
        return result ? R.ok(SUCCESS_CREATE_MSG) : R.err(ERROR_CREATE_MSG);
    }

    /**
     * 获取所有隧道列表
     * 
     * @return 包含所有隧道的响应对象
     */
    @Override
    public R getAllTunnels() {
        // 排除转发规则（入口/出口设备组模式）自动创建的隧道，"隧道管理"只展示手动创建的隧道
        List<Tunnel> tunnelList = this.list(new QueryWrapper<Tunnel>().ne("is_auto", 1));
        if (tunnelList.isEmpty()) {
            return R.ok(tunnelList);
        }

        // 已用流量：Tunnel 本身不记录用量，按 tunnel_id 汇总其下所有转发规则的 inFlow+outFlow
        List<Integer> tunnelIds = tunnelList.stream().map(t -> t.getId().intValue()).collect(Collectors.toList());
        List<Forward> forwards = forwardService.list(new QueryWrapper<Forward>().in("tunnel_id", tunnelIds));
        Map<Integer, Long> usedFlowByTunnelId = new HashMap<>();
        for (Forward forward : forwards) {
            long used = (forward.getInFlow() == null ? 0L : forward.getInFlow()) + (forward.getOutFlow() == null ? 0L : forward.getOutFlow());
            usedFlowByTunnelId.merge(forward.getTunnelId(), used, Long::sum);
        }

        List<JSONObject> result = tunnelList.stream().map(tunnel -> {
            JSONObject json = (JSONObject) JSON.toJSON(tunnel);
            json.put("usedFlow", usedFlowByTunnelId.getOrDefault(tunnel.getId().intValue(), 0L));
            return json;
        }).collect(Collectors.toList());
        return R.ok(result);
    }

    /**
     * 更新隧道及关联转发配置
     * 
     * @param tunnelUpdateDto 更新数据传输对象
     * @return 更新结果响应
     */
    @Override
    public R updateTunnel(TunnelUpdateDto tunnelUpdateDto) {
        return forwardService.runTunnelUpdate(() -> saveTunnelUpdate(tunnelUpdateDto));
    }

    private R saveTunnelUpdate(TunnelUpdateDto tunnelUpdateDto) {
        // 1. 验证隧道是否存在
        Tunnel existingTunnel = this.getOne(new QueryWrapper<Tunnel>().eq("id", tunnelUpdateDto.getId()).last("FOR UPDATE"));
        if (existingTunnel == null) {
            return R.err(ERROR_TUNNEL_NOT_FOUND);
        }

        // 2. 验证隧道名称唯一性（排除自身）
        R nameValidationResult = validateTunnelNameUniquenessForUpdate(tunnelUpdateDto.getName(), tunnelUpdateDto.getId());
        if (nameValidationResult.getCode() != 0) {
            return nameValidationResult;
        }
        String interfaceName = StringUtils.defaultString(tunnelUpdateDto.getInterfaceName()).trim();
        String tcpListenAddr;
        String udpListenAddr;
        try {
            tcpListenAddr = FluxNodeUtil.normalizeListenHost(tunnelUpdateDto.getTcpListenAddr());
            udpListenAddr = FluxNodeUtil.normalizeListenHost(tunnelUpdateDto.getUdpListenAddr());
        } catch (IllegalArgumentException e) {
            return R.err(e.getMessage());
        }
        Integer type = tunnelUpdateDto.getType() == null ? existingTunnel.getType() : tunnelUpdateDto.getType();
        Long inNodeId = tunnelUpdateDto.getInNodeId() == null ? existingTunnel.getInNodeId() : tunnelUpdateDto.getInNodeId();
        Long outNodeId = Objects.equals(type, TUNNEL_TYPE_PORT_FORWARD) ? inNodeId
                : tunnelUpdateDto.getOutNodeId() == null ? existingTunnel.getOutNodeId() : tunnelUpdateDto.getOutNodeId();
        Tunnel previous = new Tunnel();
        BeanUtils.copyProperties(existingTunnel, previous);
        boolean routeChanged = !Objects.equals(type, previous.getType()) || !Objects.equals(inNodeId, previous.getInNodeId())
                || !Objects.equals(outNodeId, previous.getOutNodeId());
        if (routeChanged) {
            Node entry = nodeService.getById(inNodeId);
            if (entry == null) return R.err(ERROR_IN_NODE_NOT_FOUND);
            TunnelDto route = new TunnelDto();
            route.setType(type);
            route.setInNodeId(inNodeId);
            route.setOutNodeId(outNodeId);
            route.setProtocol(tunnelUpdateDto.getProtocol());
            R result = setupOutNodeParameters(existingTunnel, route, entry.serverAddress());
            if (result.getCode() != 0) return result;
            existingTunnel.setType(type);
            existingTunnel.setInNodeId(inNodeId);
            existingTunnel.setInIp(entry.entryAddress());
        }
        boolean configurationChanged = routeChanged || !Objects.equals(existingTunnel.getTcpListenAddr(), tcpListenAddr)
                || !Objects.equals(existingTunnel.getUdpListenAddr(), udpListenAddr)
                || !Objects.equals(existingTunnel.getProtocol(), tunnelUpdateDto.getProtocol())
                || !StringUtils.defaultString(existingTunnel.getInterfaceName()).equals(interfaceName);

        FlowBillingHistory.Rate previousRate = FlowBillingHistory.Rate.of(existingTunnel.getFlow(), existingTunnel.getTrafficRatio());
        existingTunnel.setName(tunnelUpdateDto.getName());
        existingTunnel.setFlow(tunnelUpdateDto.getFlow());
        existingTunnel.setTcpListenAddr(tcpListenAddr);
        existingTunnel.setUdpListenAddr(udpListenAddr);
        if (tunnelUpdateDto.getTrafficRatio() != null) {
            existingTunnel.setTrafficRatio(tunnelUpdateDto.getTrafficRatio().setScale(1, RoundingMode.HALF_UP));
        }
        existingTunnel.setProtocol(tunnelUpdateDto.getProtocol());
        existingTunnel.setInterfaceName(interfaceName);
        existingTunnel.setUpdatedTime(System.currentTimeMillis());
        if (!this.updateById(existingTunnel)) {
            return R.err("隧道更新失败");
        }

        flowBillingHistory.recordChange(FlowBillingHistory.Source.TUNNEL, existingTunnel.getId(), previousRate,
                FlowBillingHistory.Rate.of(existingTunnel.getFlow(), existingTunnel.getTrafficRatio()),
                existingTunnel.getUpdatedTime());
        if (!configurationChanged) {
            return R.ok("隧道更新成功");
        }

        List<Forward> forwards = forwardService.list(new QueryWrapper<Forward>().eq("tunnel_id", existingTunnel.getId()));
        for (Forward forward : forwards) {
            if (routeChanged) {
                R result = forwardService.migrateTunnelForward(forward, previous, existingTunnel);
                if (result.getCode() != 0) return result;
                flowBillingHistory.recordRouteChange(forward.getId(), FlowBillingHistory.Route.of(forward, previous),
                        FlowBillingHistory.Route.of(forward, existingTunnel), existingTunnel.getUpdatedTime());
            }
            forwardService.queueTunnelForwardSync(forward, existingTunnel);
        }
        return R.ok(forwards.isEmpty() ? "隧道更新成功"
                : "隧道已保存，" + forwards.size() + " 条转发已加入同步队列");
    }

    /**
     * 删除隧道
     * 删除前会检查是否有转发或用户权限在使用该隧道
     * 
     * @param id 隧道ID
     * @return 删除结果响应
     */
    @Override
    public R deleteTunnel(Long id) {
        // 1. 验证隧道是否存在
        if (!isTunnelExists(id)) {
            return R.err(ERROR_TUNNEL_NOT_FOUND);
        }

        // 2. 检查隧道使用情况
        R usageCheckResult = checkTunnelUsage(id);
        if (usageCheckResult.getCode() != 0) {
            return usageCheckResult;
        }

        // 3. 执行删除操作
        boolean result = this.removeById(id);
        return result ? R.ok(SUCCESS_DELETE_MSG) : R.err(ERROR_DELETE_MSG);
    }

    /**
     * 获取用户可用的隧道列表
     * 管理员可以看到所有启用的隧道，普通用户只能看到有权限的启用隧道
     * 
     * @return 用户可用隧道列表响应
     */
    @Override
    public R userTunnel() {
        UserInfo currentUser = getCurrentUserInfo();
        
        // 根据用户角色获取隧道列表
        List<Tunnel> tunnelEntities = getUserAccessibleTunnels(currentUser);
        
        // 转换为DTO并返回
        List<TunnelListDto> tunnelDtos = convertToTunnelListDtos(tunnelEntities);
        return R.ok(tunnelDtos);
    }

    // ========== 私有辅助方法 ==========

    /**
     * 获取当前用户信息
     * 
     * @return 用户信息对象
     */
    private UserInfo getCurrentUserInfo() {
        Integer roleId = JwtUtil.getRoleIdFromToken();
        Integer userId = JwtUtil.getUserIdFromToken();
        return new UserInfo(userId, roleId);
    }

    /**
     * 验证隧道名称唯一性
     * 
     * @param tunnelName 隧道名称
     * @return 验证结果响应
     */
    private R validateTunnelNameUniqueness(String tunnelName) {
        Tunnel existTunnel = this.getOne(new QueryWrapper<Tunnel>().eq("name", tunnelName));
        if (existTunnel != null) {
            return R.err(ERROR_TUNNEL_NAME_EXISTS);
        }
        return R.ok();
    }

    /**
     * 验证隧道名称唯一性（更新时使用，排除自身）
     * 
     * @param tunnelName 隧道名称
     * @param tunnelId 隧道ID（要排除的隧道）
     * @return 验证结果响应
     */
    private R validateTunnelNameUniquenessForUpdate(String tunnelName, Long tunnelId) {
        QueryWrapper<Tunnel> query = new QueryWrapper<>();
        query.eq("name", tunnelName);
        query.ne("id", tunnelId);  // 排除自身
        Tunnel existTunnel = this.getOne(query);
        if (existTunnel != null) {
            return R.err(ERROR_TUNNEL_NAME_EXISTS);
        }
        return R.ok();
    }



    /**
     * 验证隧道转发创建时的必要参数
     *
     * @param tunnelDto 隧道创建数据传输对象
     * @return 验证结果响应
     */
    private R validateTunnelForwardCreate(TunnelDto tunnelDto) {
        // 验证出口节点不能为空
        if (tunnelDto.getOutNodeId() == null) {
            return R.err(ERROR_OUT_NODE_REQUIRED);
        }
        return R.ok();
    }

    /**
     * 构建隧道实体对象
     * 
     * @param tunnelDto 隧道创建DTO
     * @param inNode 入口节点
     * @return 构建完成的隧道对象
     */
    private Tunnel buildTunnelEntity(TunnelDto tunnelDto, Node inNode) {
        Tunnel tunnel = new Tunnel();
        BeanUtils.copyProperties(tunnelDto, tunnel);
        
        // 设置入口节点信息
        tunnel.setInNodeId(tunnelDto.getInNodeId());
        tunnel.setInIp(inNode.entryAddress());
        
        // 设置流量计算类型
        tunnel.setFlow(tunnelDto.getFlow());
        
        // 设置流量倍率，如果为空则设置默认值1.0
        if (tunnelDto.getTrafficRatio() != null) {
            tunnel.setTrafficRatio(tunnelDto.getTrafficRatio());
        } else {
            tunnel.setTrafficRatio(new BigDecimal("1.0"));
        }
        
        // 设置协议类型（仅隧道转发需要）
        if (tunnelDto.getType() == TUNNEL_TYPE_TUNNEL_FORWARD) {
            // 隧道转发时，设置协议类型，默认为tls
            String protocol = StrUtil.isNotBlank(tunnelDto.getProtocol()) ? tunnelDto.getProtocol() : "tls";
            tunnel.setProtocol(protocol);
        } else {
            // 端口转发时，协议类型为null
            tunnel.setProtocol(null);
        }
        
        return tunnel;
    }

    /**
     * 设置出口节点参数
     * 
     * @param tunnel 隧道对象
     * @param tunnelDto 隧道创建DTO
     * @return 设置结果响应
     */
    private R setupOutNodeParameters(Tunnel tunnel, TunnelDto tunnelDto, String server_ip) {
        if (tunnelDto.getType() == TUNNEL_TYPE_PORT_FORWARD) {
            // 端口转发：出口参数使用入口参数
            return setupPortForwardOutParameters(tunnel, tunnelDto, server_ip);
        } else {
            // 隧道转发：需要验证出口参数
            return setupTunnelForwardOutParameters(tunnel, tunnelDto);
        }
    }

    /**
     * 设置端口转发的出口参数
     * 
     * @param tunnel 隧道对象
     * @param tunnelDto 隧道创建DTO
     * @return 设置结果响应
     */
    private R setupPortForwardOutParameters(Tunnel tunnel, TunnelDto tunnelDto, String server_ip) {
        tunnel.setOutNodeId(tunnelDto.getInNodeId());
        tunnel.setOutIp(server_ip);
        return R.ok();
    }

    /**
     * 设置隧道转发的出口参数
     * 
     * @param tunnel 隧道对象
     * @param tunnelDto 隧道创建DTO
     * @return 设置结果响应
     */
    private R setupTunnelForwardOutParameters(Tunnel tunnel, TunnelDto tunnelDto) {
        // 验证出口节点不能为空
        if (tunnelDto.getOutNodeId() == null) {
            return R.err(ERROR_OUT_NODE_REQUIRED);
        }
        
        // 验证入口和出口不能是同一个节点
        if (tunnelDto.getInNodeId().equals(tunnelDto.getOutNodeId())) {
            return R.err(ERROR_SAME_NODE_NOT_ALLOWED);
        }
        
        // 验证协议类型
        String protocol = tunnelDto.getProtocol();
        if (StrUtil.isBlank(protocol)) {
            return R.err("协议类型必选");
        }
        
        // 验证出口节点是否存在
        Node outNode = nodeService.getById(tunnelDto.getOutNodeId());
        if (outNode == null) {
            return R.err(ERROR_OUT_NODE_NOT_FOUND);
        }
        
        // 设置出口参数
        tunnel.setOutNodeId(tunnelDto.getOutNodeId());
        tunnel.setOutIp(outNode.serverAddress());
        
        return R.ok();
    }

    /**
     * 设置隧道默认属性
     * 
     * @param tunnel 隧道对象
     */
    private void setDefaultTunnelProperties(Tunnel tunnel) {
        tunnel.setStatus(TUNNEL_STATUS_ACTIVE);
        long currentTime = System.currentTimeMillis();
        tunnel.setCreatedTime(currentTime);
        tunnel.setUpdatedTime(currentTime);
    }

    /**
     * 检查隧道是否存在
     * 
     * @param tunnelId 隧道ID
     * @return 隧道是否存在
     */
    private boolean isTunnelExists(Long tunnelId) {
        return this.getById(tunnelId) != null;
    }

    /**
     * 检查隧道使用情况
     * 
     * @param tunnelId 隧道ID
     * @return 检查结果响应
     */
    private R checkTunnelUsage(Long tunnelId) {
        // 检查转发使用情况
        R forwardCheckResult = checkForwardUsage(tunnelId);
        if (forwardCheckResult.getCode() != 0) {
            return forwardCheckResult;
        }

        // 检查用户权限使用情况
        return checkUserPermissionUsage(tunnelId);
    }

    /**
     * 检查转发使用情况
     * 
     * @param tunnelId 隧道ID
     * @return 检查结果响应
     */
    private R checkForwardUsage(Long tunnelId) {
        QueryWrapper<Forward> forwardQuery = new QueryWrapper<>();
        forwardQuery.eq("tunnel_id", tunnelId);
        long forwardCount = forwardService.count(forwardQuery);
        
        if (forwardCount > 0) {
            String errorMsg = String.format(ERROR_FORWARDS_IN_USE, forwardCount);
            return R.err(errorMsg);
        }
        
        return R.ok();
    }

    /**
     * 检查用户权限使用情况
     * 
     * @param tunnelId 隧道ID
     * @return 检查结果响应
     */
    private R checkUserPermissionUsage(Long tunnelId) {
        QueryWrapper<UserTunnel> userTunnelQuery = new QueryWrapper<>();
        userTunnelQuery.eq("tunnel_id", tunnelId);
        long userTunnelCount = userTunnelService.count(userTunnelQuery);
        
        if (userTunnelCount > 0) {
            String errorMsg = String.format(ERROR_USER_PERMISSIONS_IN_USE, userTunnelCount);
            return R.err(errorMsg);
        }
        
        return R.ok();
    }

    /**
     * 获取用户可访问的隧道列表
     * 
     * @param userInfo 用户信息
     * @return 隧道列表
     */
    private List<Tunnel> getUserAccessibleTunnels(UserInfo userInfo) {
        if (userInfo.getRoleId() == ADMIN_ROLE_ID) {
            // 管理员：获取所有启用状态的隧道
            return getActiveTunnels();
        } else {
            // 普通用户：根据权限获取启用状态的隧道
            return getUserAuthorizedTunnels(userInfo.getUserId());
        }
    }

    /**
     * 获取所有启用状态的隧道
     * 
     * @return 启用状态的隧道列表
     */
    private List<Tunnel> getActiveTunnels() {
        return this.list(new QueryWrapper<Tunnel>().eq("status", TUNNEL_STATUS_ACTIVE));
    }

    /**
     * 获取用户有权限的启用隧道
     * 
     * @param userId 用户ID
     * @return 用户有权限的隧道列表
     */
    private List<Tunnel> getUserAuthorizedTunnels(Integer userId) {
        List<UserTunnel> userTunnels = userTunnelMapper.selectList(
            new QueryWrapper<UserTunnel>().eq("user_id", userId)
        );
        
        if (userTunnels.isEmpty()) {
            return java.util.Collections.emptyList(); // 返回空列表
        }
        
        List<Integer> tunnelIds = userTunnels.stream()
                .map(UserTunnel::getTunnelId)
                .collect(Collectors.toList());
                
        return this.list(new QueryWrapper<Tunnel>()
                .in("id", tunnelIds)
                .eq("status", TUNNEL_STATUS_ACTIVE));
    }

    /**
     * 将隧道实体列表转换为DTO列表
     * 
     * @param tunnelEntities 隧道实体列表
     * @return 隧道DTO列表
     */
    private List<TunnelListDto> convertToTunnelListDtos(List<Tunnel> tunnelEntities) {
        return tunnelEntities.stream()
                .map(this::convertToTunnelListDto)
                .collect(Collectors.toList());
    }

    /**
     * 将Tunnel实体转换为TunnelListDto
     * 
     * @param tunnel 隧道实体
     * @return 隧道列表DTO
     */
    private TunnelListDto convertToTunnelListDto(Tunnel tunnel) {
        TunnelListDto dto = new TunnelListDto();
        dto.setId(tunnel.getId().intValue());
        dto.setName(tunnel.getName());
        dto.setIp(tunnel.getInIp());
        dto.setType(tunnel.getType());
        dto.setProtocol(tunnel.getProtocol());
        
        // 获取入口节点的端口范围信息
        if (tunnel.getInNodeId() != null) {
            Node inNode = nodeService.getById(tunnel.getInNodeId());
            if (inNode != null) {
                dto.setInNodePortSta(inNode.getPortSta());
                dto.setInNodePortEnd(inNode.getPortEnd());
                dto.setInNodePortRanges(inNode.getPortRanges());
            }
        }
        
        return dto;
    }

    /**
     * 隧道诊断功能
     * 
     * @param tunnelId 隧道ID
     * @return 诊断结果响应
     */
    @Override
    public R diagnoseTunnel(Long tunnelId) {
        return diagnoseTunnel(tunnelId, null);
    }

    @Override
    public R diagnoseTunnel(Long tunnelId, Integer probeIndex) {
        // 1. 验证隧道、入口出口节点；任一不满足直接返回原因
        DiagnosisContext context = loadDiagnosisContext(tunnelId);
        if (context.error != null) {
            return context.error;
        }
        Tunnel tunnel = context.tunnel;

        // 2. 按隧道类型生成要诊断的目标，按「站点设置·诊断连接次数」逐个执行（与转发规则诊断共用同一套 TCP ping 实现，
        // 见 TcpPingDiagnosisUtil：次数、超时、逐次连接尝试明细的展示方式保持一致）
        if (probeIndex != null && (probeIndex < 0 || (probeIndex >= context.probes.size()
                && !(probeIndex == 0 && context.probes.isEmpty())))) {
            return R.err("诊断段已变更，请重新诊断");
        }
        List<TcpPingDiagnosisResult> results = (probeIndex == null || context.probes.isEmpty())
                ? context.probes.stream().map(TcpPingDiagnosisUtil::run).toList()
                : List.of(TcpPingDiagnosisUtil.run(context.probes.get(probeIndex)));
        Map<String, Object> dispatchStats = TcpPingDiagnosisUtil.buildDispatchStats(results);

        Map<String, Object> diagnosisReport = new HashMap<>();
        diagnosisReport.put("tunnelId", tunnelId);
        diagnosisReport.put("tunnelName", tunnel.getName());
        diagnosisReport.put("tunnelType", tunnel.getType() == TUNNEL_TYPE_PORT_FORWARD ? "端口转发" : "隧道转发");
        diagnosisReport.put("results", results);
        diagnosisReport.put("probeCount", context.probes.size());
        diagnosisReport.put("probePlanVersion", TcpPingDiagnosisUtil.planVersion(context.probes));
        diagnosisReport.put("dispatchStats", dispatchStats);
        diagnosisReport.put("timestamp", System.currentTimeMillis());

        return R.ok(diagnosisReport);
    }

    /**
     * 诊断详情：点开某一段的详细结果时，只对这一段重新测试，连接次数使用「站点设置·诊断详情连接次数」，
     * 与首次诊断的次数分开；目标必须是该隧道本来要诊断的那几个，防止借此让节点测任意地址
     */
    @Override
    public R diagnoseTunnelDetail(Long tunnelId, String leg, String targetIp, Integer targetPort) {
        DiagnosisContext context = loadDiagnosisContext(tunnelId);
        if (context.error != null) {
            return context.error;
        }
        TcpPingDiagnosisUtil.Probe probe = TcpPingDiagnosisUtil.findProbe(context.probes, leg, targetIp, targetPort);
        if (probe == null) {
            return R.err("诊断目标不属于该隧道");
        }
        return R.ok(TcpPingDiagnosisUtil.run(probe, TcpPingDiagnosisUtil.getDetailPingCount()));
    }

    /** 隧道诊断的前置校验结果：失败时 error 有值，成功时带上隧道与要诊断的目标 */
    private static class DiagnosisContext {
        R error;
        Tunnel tunnel;
        List<TcpPingDiagnosisUtil.Probe> probes = new ArrayList<>();
    }

    private DiagnosisContext loadDiagnosisContext(Long tunnelId) {
        DiagnosisContext context = new DiagnosisContext();

        // 1. 验证隧道是否存在
        Tunnel tunnel = this.getById(tunnelId);
        if (tunnel == null) {
            context.error = R.err(ERROR_TUNNEL_NOT_FOUND);
            return context;
        }

        // 1.1 隧道被禁用时没有在跑，诊断没有意义，拒绝执行
        // （前端按钮已经据此禁用，这里是防止绕过前端直接调接口）
        if (tunnel.getStatus() == null || tunnel.getStatus() != TUNNEL_STATUS_ACTIVE) {
            context.error = R.err("隧道未处于启用状态，暂不能诊断");
            return context;
        }

        // 2. 获取入口和出口节点信息
        Node inNode = nodeService.getById(tunnel.getInNodeId());
        if (inNode == null) {
            context.error = R.err(ERROR_IN_NODE_NOT_FOUND);
            return context;
        }

        context.tunnel = tunnel;
        if (tunnel.getType() == TUNNEL_TYPE_PORT_FORWARD) {
            // 端口转发：只给入口节点发送诊断指令，TCP ping谷歌443端口
            context.probes.add(new TcpPingDiagnosisUtil.Probe(inNode, "www.google.com", 443, "入口->外网", "inbound", null));
        } else {
            Node outNode = nodeService.getById(tunnel.getOutNodeId());
            if (outNode == null) {
                context.error = R.err(ERROR_OUT_NODE_NOT_FOUND);
                return context;
            }
            // 隧道转发：入口TCP ping出口，出口TCP ping谷歌443端口
            int outNodePort = getOutNodeTcpPort(tunnel.getId());
            TcpPingDiagnosisUtil.addServerProbes(context.probes, inNode, outNode.serverAddress(), outNodePort, "入口->出口", "inbound", null);
            context.probes.add(new TcpPingDiagnosisUtil.Probe(outNode, "www.google.com", 443, "出口->外网", "outbound", null));
        }
        return context;
    }

    /**
     * 获取出口节点的TCP端口
     * 通过隧道ID查找转发服务的出口端口，如果没有则使用默认SSH端口22
     * 
     * @param tunnelId 隧道ID
     * @return TCP端口号
     */
    private int getOutNodeTcpPort(Long tunnelId) {
        List<Forward> forwards = forwardService.list(new QueryWrapper<Forward>().eq("tunnel_id", tunnelId).eq("status", TUNNEL_STATUS_ACTIVE));
        if (!forwards.isEmpty()) {
            return forwards.get(0).getOutPort();
        }
        // 如果没有转发服务，使用默认SSH端口22
        return 22;
    }



    // ========== 内部数据类 ==========

    /**
     * 用户信息封装类
     */
    @Data
    private static class UserInfo {
        private final Integer userId;
        private final Integer roleId;
    }

}
