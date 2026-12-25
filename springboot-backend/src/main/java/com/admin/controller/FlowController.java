package com.admin.controller;

import com.admin.common.aop.LogAnnotation;
import com.admin.common.dto.FlowDto;
import com.admin.common.dto.FluxNodeConfigDto;
import com.admin.common.dto.FluxNodeDto;
import com.admin.common.lang.R;
import com.admin.common.task.ResetFlowAsync;
import com.admin.common.task.CheckFluxNodeConfigAsync;
import com.admin.common.utils.AESCrypto;
import com.admin.common.utils.TunnelResolver;
import com.admin.entity.*;
import com.admin.service.FlowBillingHistory;
import com.admin.service.TrafficSpoolAliases;
import com.admin.service.NodeDailyRawFlowService;
import com.admin.service.PackagePlanService;
import com.admin.service.UserDailyRawFlowService;
import com.admin.mapper.StatisticsFlowMapper;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import lombok.extern.slf4j.Slf4j;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.time.ZoneId;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.List;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * 流量上报控制器
 * 处理节点上报的流量数据，更新用户和隧道的流量统计
 * <p>
 * 主要功能：
 * 1. 接收并处理节点上报的流量数据
 * 2. 更新转发、用户和隧道的流量统计
 * 3. 检查用户总流量限制，超限时暂停所有服务
 * 4. 检查隧道流量限制，超限时暂停对应服务
 * 5. 检查用户到期时间，到期时暂停所有服务
 * 6. 检查隧道权限到期时间，到期时暂停对应服务
 * 7. 检查用户状态，状态不为1时暂停所有服务
 * 8. 检查转发状态，状态不为1时暂停对应转发
 * 9. 检查用户隧道权限状态，状态不为1时暂停对应转发

 */
@RestController
@RequestMapping("/flow")
@CrossOrigin
@Slf4j
public class FlowController extends BaseController {

    // 常量定义
    private static final String SUCCESS_RESPONSE = "ok";
    private static final long DEPLOYMENT_TAIL_MS = 60_000L;
    private static final String DEFAULT_USER_TUNNEL_ID = "0";
    // 设备组模式（入口/出口设备组）普通用户转发：没有真实 UserTunnel 行可查，
    // 但仍需按账号自身额度检查，与 "0"（管理员，完全跳过检查）语义不同
    private static final String DEVICE_GROUP_USER_TUNNEL_ID = String.valueOf(TunnelResolver.DEVICE_GROUP_USER_TUNNEL_ID);

    // 缓存加密器实例，避免重复创建
    private static final ConcurrentHashMap<String, AESCrypto> CRYPTO_CACHE = new ConcurrentHashMap<>();

    @Resource
    CheckFluxNodeConfigAsync checkFluxNodeConfigAsync;

    @Resource
    TunnelResolver tunnelResolver;

    @Resource
    PackagePlanService packagePlanService;

    @Resource
    ResetFlowAsync resetFlow;

    @Resource
    FlowBillingHistory flowBillingHistory;

    @Resource
    TrafficSpoolAliases trafficSpoolAliases;

    @Resource
    UserDailyRawFlowService userDailyRawFlowService;

    @Resource
    NodeDailyRawFlowService nodeDailyRawFlowService;

    @Resource
    TransactionTemplate transactionTemplate;

    @Resource
    JdbcTemplate jdbc;

    @Resource
    StatisticsFlowMapper statisticsFlowMapper;

    /**
     * 加密消息包装器
     */
    public static class EncryptedMessage {
        private boolean encrypted;
        private String data;
        private Long timestamp;

        // getters and setters
        public boolean isEncrypted() {
            return encrypted;
        }

        public void setEncrypted(boolean encrypted) {
            this.encrypted = encrypted;
        }

        public String getData() {
            return data;
        }

        public void setData(String data) {
            this.data = data;
        }

        public Long getTimestamp() {
            return timestamp;
        }

        public void setTimestamp(Long timestamp) {
            this.timestamp = timestamp;
        }
    }

    @Value("${NODE_WEBSOCKET_URL:/system-info}")
    private String nodeWebSocketUrl;

    @GetMapping("/config")
    public ResponseEntity<Map<String, String>> connectionConfig(
            @RequestHeader(value = "X-Node-Secret", required = false) String secret) {
        if (secret == null || secret.isBlank()
                || nodeService.getOne(new QueryWrapper<Node>().eq("secret", secret)) == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(Map.of("websocketUrl", nodeWebSocketUrl));
    }

    @PostMapping("/config")
    @LogAnnotation
    public String config(@RequestBody String rawData, String secret) {
        Node node = nodeService.getOne(new QueryWrapper<Node>().eq("secret", secret));
        if (node == null) return SUCCESS_RESPONSE;

        try {
            // 尝试解密数据
            String decryptedData = decryptIfNeeded(rawData, secret);

            // 解析为FluxNodeConfigDto
            FluxNodeConfigDto fluxNodeConfigDto = JSON.parseObject(decryptedData, FluxNodeConfigDto.class);
            checkFluxNodeConfigAsync.cleanNodeConfigs(node.getId().toString(), fluxNodeConfigDto);

            log.info("节点 {} 配置数据接收成功{}", node.getId(), isEncryptedMessage(rawData) ? "（已解密）" : "");

        } catch (Exception e) {
            log.error("处理节点 {} 配置数据失败: {}", node.getId(), e.getMessage());
        }

        return SUCCESS_RESPONSE;
    }

    /**
     * 处理流量数据上报
     *
     * @param rawData 原始数据（可能是加密的）
     * @param secret  节点密钥
     * @return 处理结果
     */
    @PostMapping("/spool-aliases")
    public ResponseEntity<List<String>> trafficSpoolAliases(String secret, String addr) {
        Node node = secret == null ? null : nodeService.getOne(new QueryWrapper<Node>().eq("secret", secret));
        if (node == null) {
            return ResponseEntity.status(401).build();
        }
        trafficSpoolAliases.remember(node.getId(), addr, secret);
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(trafficSpoolAliases.list(node.getId()));
    }

    @RequestMapping("/upload")
    @LogAnnotation
    public String uploadFlowData(@RequestBody String rawData, String secret) {
        // 1. 验证节点权限，顺带取出上报节点本身（用于按节点维度记录当日原始流量）
        Node reportingNode = nodeService.getOne(new QueryWrapper<Node>().eq("secret", secret));
        if (reportingNode == null) {
            return "unauthorized";
        }

        // 2. 尝试解密数据
        String decryptedData = decryptIfNeeded(rawData, secret);

        // 3. 解析为FlowDto列表
        FlowDto flowDataList = JSONObject.parseObject(decryptedData, FlowDto.class);
        if (Objects.equals(flowDataList.getN(), "web_api")) {
            return SUCCESS_RESPONSE;
        }

        // 记录日志
        log.info("节点上报流量数据{}", flowDataList);
        // 4. 处理流量数据
        return processFlowData(flowDataList, reportingNode.getId());
    }

    /**
     * 检测消息是否为加密格式
     */
    private boolean isEncryptedMessage(String data) {
        try {
            JSONObject json = JSON.parseObject(data);
            return json.getBooleanValue("encrypted");
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 根据需要解密数据
     */
    private String decryptIfNeeded(String rawData, String secret) {
        if (rawData == null || rawData.trim().isEmpty()) {
            throw new IllegalArgumentException("数据不能为空");
        }

        try {
            // 尝试解析为加密消息格式
            EncryptedMessage encryptedMessage = JSON.parseObject(rawData, EncryptedMessage.class);

            if (encryptedMessage.isEncrypted() && encryptedMessage.getData() != null) {
                // 获取或创建加密器
                AESCrypto crypto = getOrCreateCrypto(secret);
                if (crypto == null) {
                    log.info("收到加密消息但无法创建解密器，使用原始数据");
                    return rawData;
                }

                // 解密数据
                String decryptedData = crypto.decryptString(encryptedMessage.getData());
                return decryptedData;
            }
        } catch (Exception e) {
            // 解析失败，可能是非加密格式，直接返回原始数据
            log.info("数据未加密或解密失败，使用原始数据: {}", e.getMessage());
        }

        return rawData;
    }

    /**
     * 获取或创建加密器实例
     */
    private AESCrypto getOrCreateCrypto(String secret) {
        return CRYPTO_CACHE.computeIfAbsent(secret, AESCrypto::create);
    }

    /**
     * 处理流量数据的核心逻辑
     */
    private String processFlowData(FlowDto flowDataList, Long reportingNodeId) {
        String[] serviceIds = parseServiceName(flowDataList.getN());
        if (serviceIds.length < 3) {
            // 节点上可能还存在非转发业务的服务（如内置/临时监听），其上报的服务名不符合
            // "forwardId_userId_userTunnelId" 约定，忽略即可，避免整个上报请求异常
            log.info("流量上报服务名称格式异常，已忽略: {}", flowDataList.getN());
            return SUCCESS_RESPONSE;
        }
        String forwardId = serviceIds[0];
        String userId = serviceIds[1];

        if (!forwardId.matches("[0-9]{1,19}")) {
            return SUCCESS_RESPONSE;
        }
        long id;
        try {
            id = Long.parseLong(forwardId);
        } catch (NumberFormatException e) {
            return SUCCESS_RESPONSE;
        }
        // A node can report from its new listener before the panel commits the route.
        if (forwardService.hasPendingDeploymentEntry(id, reportingNodeId)) {
            return "retry";
        }
        Forward active = forwardService.getById(forwardId);
        ZonedDateTime receivedAt = ZonedDateTime.now();
        long receivedMs = receivedAt.toInstant().toEpochMilli();
        Long sample = flowDataList.getSampledAtMs();
        boolean timestamped = flowDataList.getStreamId() != null && flowDataList.getSequence() != null
                && sample != null && sample > 0 && sample <= receivedMs + DEPLOYMENT_TAIL_MS;
        FlowBillingHistory.DeletedForward archive = active == null && timestamped
                ? flowBillingHistory.deletedForward(id) : null;
        Forward forward = archive == null ? active : archive.forward();
        Tunnel reportTunnel = active == null ? null : tunnelResolver.resolveTunnel(active);
        FlowBillingHistory.Route current = archive != null ? archive.route()
                : active == null ? null : FlowBillingHistory.Route.of(active, reportTunnel);
        long end = timestamped ? Math.min(sample, receivedMs) : receivedMs;
        Long startField = flowDataList.getSampleStartMs();
        TrafficSamples samples = timestamped ? TrafficSamples.decode(flowDataList, end - sample) : null;
        long start = timestamped && startField != null && startField > 0 && startField <= sample
                ? Math.max(1L, end - (sample - startField)) : end;
        // The interval is half-open. Timestamped buckets can include the last reported millisecond.
        if (start == end || samples != null) {
            end++;
        }
        String name = buildServiceName(forwardId, userId, serviceIds[2]);
        boolean stray = isStrayReport(active, reportTunnel, userId, reportingNodeId);
        boolean validReport = forward != null && matchesDeployment(forward, reportingNodeId, userId, reportingNodeId, flowDataList);
        if (validReport && archive != null) {
            validReport = start <= archive.deletedAt() + DEPLOYMENT_TAIL_MS;
            if (validReport) {
                start = Math.min(start, archive.deletedAt());
                end = Math.min(end, archive.deletedAt() + 1);
            }
        }
        List<FlowWindow> windows = validReport
                ? reportWindows(forward.getId(), current, reportingNodeId, start, end, receivedMs, timestamped)
                : List.of();
        if (windows.isEmpty()) {
            log.warn("节点 {} 的流量上报未通过校验，已忽略: {}", reportingNodeId, flowDataList);
            if (stray) {
                pauseStrayService(reportingNodeId, name);
            }
            return SUCCESS_RESPONSE;
        }

        String streamId = flowDataList.getStreamId();
        Long sequence = flowDataList.getSequence();
        if (streamId == null || !streamId.matches("[0-9a-v]{20}") || sequence == null || sequence <= 0) {
            log.warn("节点 {} 的流量上报缺少有效编号，请升级节点后重新上报", reportingNodeId);
            return "invalid_report_id";
        }

        try {
            Math.addExact(flowDataList.getU(), flowDataList.getD());
        } catch (ArithmeticException e) {
            log.warn("节点 {} 的流量换算超出范围: {}", reportingNodeId, flowDataList.getN());
            return SUCCESS_RESPONSE;
        }
        Set<String> affectedGrants = recordReport(forward, archive != null, windows, reportingNodeId, flowDataList, receivedAt, samples);
        if (affectedGrants == null) {
            return SUCCESS_RESPONSE;
        }

        try {
            if (archive != null) {
                checkUserRelatedLimits(userId, null);
                for (String grant : affectedGrants) {
                    checkUserTunnelRelatedLimits(grant, null, userId);
                }
                return SUCCESS_RESPONSE;
            }
            if (stray) {
                pauseStrayService(reportingNodeId, name);
            }
            Forward latest = forwardService.getById(forwardId);
            if (latest == null) {
                return SUCCESS_RESPONSE;
            }
            Tunnel latestTunnel = tunnelResolver.resolveTunnel(latest);
            FlowBillingHistory.Route latestRoute = FlowBillingHistory.Route.of(latest, latestTunnel);
            boolean historical = windows.stream().anyMatch(window -> !window.route().sameAttachment(latestRoute));
            if (latestTunnel != null && latest.getTunnelId() == null && Integer.valueOf(0).equals(latestTunnel.getStatus())) {
                pauseService(Collections.singletonList(latest), historical ? null : name);
            } else {
                String currentGrant = grantId(tunnelResolver.resolveUserTunnel(latest.getUserId(), latest));
                enforceLimits(latest, currentGrant, userId, historical ? null : name);
                for (String grant : affectedGrants) {
                    if (!Objects.equals(grant, currentGrant)) {
                        checkUserTunnelRelatedLimits(grant, null, userId);
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("已记录转发 {} 的流量，检查限额失败", forwardId, e);
        }
        return SUCCESS_RESPONSE;
    }

    private static String grantId(UserTunnel grant) {
        return grant != null ? String.valueOf(grant.getId()) : DEFAULT_USER_TUNNEL_ID;
    }

    private void enforceLimits(Forward forward, String userTunnelId, String userId, String name) {
        // 7. 检查和服务暂停操作
        if (Objects.equals(userTunnelId, DEFAULT_USER_TUNNEL_ID)) {
            User owner = userService.getById(userId);
            if (forward.getTunnelId() != null && !isAdminOwner(owner)) {
                pauseService(Collections.singletonList(forward), name);
            } else if (!isAdminOwner(owner) || Objects.equals(owner.getStatus(), 0)) {
                checkUserRelatedLimits(userId, name);
            }
        } else if (Objects.equals(userTunnelId, DEVICE_GROUP_USER_TUNNEL_ID)) {
            // 设备组模式的普通用户转发：没有真实UserTunnel行可查，仅检查账号自身额度
            checkUserRelatedLimits(userId, name);
        } else {
            // 隧道模式的普通用户转发：账号额度 + 隧道权限额度都要检查
            checkUserRelatedLimits(userId, name);
            checkUserTunnelRelatedLimits(userTunnelId, name, userId);
        }
    }

    /**
     * 节点密钥只能证明上报来自某个节点，而普通用户也能拿到自建节点的密钥，所以还要确认：
     * 规则属于服务名里的用户、上报节点是规则的入口节点、流量值不为负（负数会减少已用流量）。
     * 出口节点的服务不上报流量（节点程序跳过了 _tls 服务的统计），不能接受它的上报，否则出口节点的所有者能多报别人的流量。
     */
    static boolean isTrustedFlowReport(Forward forward, Tunnel tunnel, String userId, Long reportingNodeId, FlowDto flow) {
        return matchesDeployment(forward, tunnel == null ? null : tunnel.getInNodeId(), userId, reportingNodeId, flow);
    }

    private static boolean matchesDeployment(Forward forward, Long entryNodeId, String userId, Long reportingNodeId, FlowDto flow) {
        return forward != null && reportingNodeId != null && reportingNodeId.equals(entryNodeId)
                && Objects.equals(String.valueOf(forward.getUserId()), userId)
                && flow.getU() != null && flow.getD() != null && flow.getU() >= 0 && flow.getD() >= 0;
    }

    /** 服务名对得上这条规则，但上报节点不是它的入口节点 */
    static boolean isStrayReport(Forward forward, Tunnel tunnel, String userId, Long reportingNodeId) {
        return forward != null && tunnel != null && reportingNodeId != null
                && Objects.equals(String.valueOf(forward.getUserId()), userId)
                && !reportingNodeId.equals(tunnel.getInNodeId());
    }

    void pauseStrayService(Long nodeId, String serviceName) {
        FluxNodeDto result = forwardService.pauseStrayReportedService(nodeId, serviceName);
        if (!Objects.equals(result.getMsg(), "OK")) {
            log.warn("暂停节点 {} 上残留的服务 {} 失败: {}", nodeId, serviceName, result.getMsg());
        }
    }

    /** 只有规则所有者确实是管理员才能跳过限额，查不到用户时不算 */
    static boolean isAdminOwner(User owner) {
        return owner != null && Integer.valueOf(0).equals(owner.getRoleId());
    }

    private void checkUserRelatedLimits(String userId, String name) {

        // 重新查询用户以获取最新的流量数据
        User updatedUser = userService.getById(userId);
        if (updatedUser == null) return;

        if (Objects.equals(updatedUser.getStatus(), 0) || (!isAdminOwner(updatedUser)
                && (updatedUser.getPackageId() == null || packagePlanService.getById(updatedUser.getPackageId()) == null))) {
            pauseAllUserServices(userId, name);
            return;
        }

        // 检查用户总流量限制
        if (updatedUser.hasExhaustedTraffic()) {
            List<Forward> forwards = forwardService.list(new QueryWrapper<Forward>().eq("user_id", userId));
            pauseForExhaustedQuota(forwards, name, Integer.valueOf(userId), null);
            return;
        }

        // 检查用户到期时间
        if (updatedUser.getExpTime() != null && updatedUser.getExpTime() <= new Date().getTime()) {
            pauseAllUserServices(userId, name);
        }
    }

    public void pauseAllUserServices(String userId, String name) {
        List<Forward> forwardList = forwardService.list(new QueryWrapper<Forward>().eq("user_id", userId));
        pauseService(forwardList, name);
    }

    public void checkUserTunnelRelatedLimits(String userTunnelId, String name, String userId) {

        UserTunnel userTunnel = userTunnelService.getById(userTunnelId);
        if (userTunnel == null) return;
        if (!Objects.equals(userTunnel.getStatus(), 1)
                || (userTunnel.getExpTime() != null && userTunnel.getExpTime() <= System.currentTimeMillis())) {
            pauseService(forwardsInTunnel(userTunnel.getTunnelId(), userId), name);
        } else if (userTunnel.getFlow() != null
                && User.quotaExhausted(userTunnel.getFlow(), userTunnel.getInFlow(), userTunnel.getOutFlow())) {
            pauseForExhaustedQuota(forwardsInTunnel(userTunnel.getTunnelId(), userId), name,
                    Integer.valueOf(userId), userTunnel.getId());
        }
    }

    private List<Forward> forwardsInTunnel(Integer tunnelId, String userId) {
        return forwardService.list(new QueryWrapper<Forward>().eq("tunnel_id", tunnelId).eq("user_id", userId));
    }

    private void pauseForExhaustedQuota(List<Forward> forwards, String reportedName, Integer userId, Integer grantId) {
        pauseService(forwards, reportedName,
                (id, serviceName) -> forwardService.pauseForwardForExhaustedQuota(id, userId, grantId, serviceName));
    }

    /**
     * 暂停一批规则。reportedName 是触发这次检查的上报服务名，只属于其中一条规则；
     * 其余规则要用各自的服务名，否则后台显示已暂停，节点上实际还在转发。
     */
    public void pauseService(List<Forward> forwardList, String reportedName) {
        pauseService(forwardList, reportedName, forwardService::pauseForwardForPolicy);
    }

    private void pauseService(List<Forward> forwardList, String reportedName, BiFunction<Long, String, R> pause) {
        for (Forward forward : forwardList) {
            if (!shouldPause(forward, reportedName)) {
                continue;
            }
            R result = pause.apply(forward.getId(), isReportedForward(forward, reportedName) ? reportedName : null);
            if (result.getCode() != 0) {
                log.warn("暂停转发 {} 失败: {}", forward.getId(), result.getMsg());
            }
        }
    }

    private static boolean isReportedForward(Forward forward, String reportedName) {
        return reportedName != null && reportedName.startsWith(forward.getId() + "_");
    }

    /** 已暂停的规则不用重复发送；但正在上报流量的规则说明节点上还在运行，即使后台显示已暂停也要再停一次 */
    static boolean shouldPause(Forward forward, String reportedName) {
        return isReportedForward(forward, reportedName) || !Objects.equals(forward.getStatus(), 0);
    }

    static FlowDto bill(FlowDto raw, Tunnel tunnel) {
        return bill(raw, FlowBillingHistory.Rate.of(tunnel.getFlow(), tunnel.getTrafficRatio()));
    }

    private static FlowDto bill(FlowDto raw, FlowBillingHistory.Rate rate) {
        FlowDto billed = new FlowDto();
        billed.setU(scaledBytes(raw.getU(), rate.multiplier()));
        billed.setD(rate.singleDirection() ? 0L : scaledBytes(raw.getD(), rate.multiplier()));
        Math.addExact(billed.getU(), billed.getD());
        return billed;
    }

    private static long scaledBytes(long bytes, BigDecimal ratio) {
        if (ratio.signum() < 0) {
            throw new ArithmeticException("negative traffic ratio");
        }
        return BigDecimal.valueOf(bytes).multiply(ratio).toBigInteger().longValueExact();
    }

    private record FlowWindow(long start, long end, FlowBillingHistory.Route route) {}

    private List<FlowWindow> reportWindows(long forwardId, FlowBillingHistory.Route current, long nodeId,
                                           long start, long end, long receivedAt, boolean timestamped) {
        if (!timestamped) {
            return Objects.equals(current.entryNodeId(), nodeId)
                    ? List.of(new FlowWindow(start, end, current)) : List.of();
        }
        List<FlowWindow> windows = entryWindows(forwardId, current, nodeId, start, end);
        if (!windows.isEmpty()) {
            return windows;
        }
        if (Objects.equals(current.entryNodeId(), nodeId) && end <= receivedAt) {
            // The new listener can take its first checkpoint before its deployment transaction commits.
            List<FlowWindow> next = entryWindows(forwardId, current, nodeId, end, Math.min(receivedAt + 1, end + DEPLOYMENT_TAIL_MS));
            if (!next.isEmpty()) {
                FlowWindow first = next.get(0);
                return List.of(new FlowWindow(first.start(), first.start() + 1, first.route()));
            }
        } else if (!Objects.equals(current.entryNodeId(), nodeId)) {
            // A stopped or draining deployment can take its last checkpoint just after the switch.
            List<FlowWindow> previous = entryWindows(forwardId, current, nodeId, Math.max(0L, start - DEPLOYMENT_TAIL_MS), start);
            if (!previous.isEmpty()) {
                FlowWindow tail = previous.get(previous.size() - 1);
                return List.of(new FlowWindow(tail.end() - 1, tail.end(), tail.route()));
            }
        }
        return List.of();
    }

    private List<FlowWindow> entryWindows(long forwardId, FlowBillingHistory.Route current, long nodeId, long start, long end) {
        TreeSet<Long> routes = new TreeSet<>(flowBillingHistory.routeBoundaries(forwardId, start, end));
        routes.add(end);
        List<FlowWindow> windows = new ArrayList<>();
        long left = start;
        for (long right : routes) {
            FlowBillingHistory.Route route = flowBillingHistory.routeAt(forwardId, left, current);
            TreeSet<Long> entries = new TreeSet<>(flowBillingHistory.entryBoundaries(route, left, right));
            entries.add(right);
            for (long boundary : entries) {
                if (Objects.equals(route.entryNodeId(), nodeId)) {
                    windows.add(new FlowWindow(left, boundary, route));
                }
                left = boundary;
                if (left < right) {
                    route = flowBillingHistory.routeAt(forwardId, left, current);
                }
            }
        }
        return windows;
    }

    private Set<String> recordReport(Forward forward, boolean deleted, List<FlowWindow> windows, long nodeId,
                                     FlowDto raw, ZonedDateTime receivedAt, TrafficSamples samples) {
        return transactionTemplate.execute(status -> {
            if (!claimReport(raw)) {
                return null;
            }
            ZonedDateTime now = ZonedDateTime.now(receivedAt.getZone());
            User user = userService.getOne(new QueryWrapper<User>()
                    .select("id", "flow_reset_time", "flow_reset_clock", "last_flow_reset_at")
                    .eq("id", forward.getUserId()).last("FOR UPDATE"));
            if (user != null) {
                if (!resetFlow.advanceUserCycle(user, now)) {
                    throw new IllegalStateException("账号流量周期更新失败");
                }
                user.setLastFlowResetAt(ResetFlowAsync.userCycleBoundary(user, now));
            }
            if (user == null && !deleted) {
                throw new IllegalStateException("流量所属账号不存在");
            }

            Map<Integer, UserTunnel> grants = new HashMap<>();
            if (user != null) {
                windows.stream().map(window -> window.route().tunnelId()).filter(Objects::nonNull).distinct().sorted()
                        .forEach(tunnelId -> {
                            UserTunnel grant = userTunnelService.getOne(new QueryWrapper<UserTunnel>()
                                    .select("id", "flow_reset_time", "last_flow_reset_at")
                                    .eq("user_id", forward.getUserId()).eq("tunnel_id", tunnelId).last("FOR UPDATE"));
                            if (grant != null) {
                                if (!resetFlow.advanceGrantCycle(grant, now)) {
                                    throw new IllegalStateException("隧道流量周期更新失败");
                                }
                                grant.setLastFlowResetAt(ResetFlowAsync.grantCycleBoundary(grant, now));
                                grants.put(tunnelId, grant);
                            }
                        });
            }
            Forward locked = deleted ? null : forwardService.getOne(new QueryWrapper<Forward>()
                    .select("id", "last_flow_reset_at").eq("id", forward.getId()).eq("user_id", forward.getUserId())
                    .last("FOR UPDATE"));
            if (!deleted && locked == null) {
                throw new IllegalStateException("转发已变更，请重试流量上报");
            }

            long totalDuration = windows.stream().mapToLong(window -> window.end() - window.start()).sum();
            long elapsed = 0;
            Set<String> affected = new LinkedHashSet<>();
            Map<FlowBillingHistory.Rate, FlowDto> billedTotals = new HashMap<>();
            for (FlowWindow window : windows) {
                UserTunnel grant = window.route().tunnelId() == null ? null : grants.get(window.route().tunnelId());
                TreeSet<Long> boundaries = billingBoundaries(window, receivedAt,
                        user == null ? null : user.getLastFlowResetAt(), grant == null ? null : grant.getLastFlowResetAt(),
                        locked == null ? null : locked.getLastFlowResetAt());
                long start = window.start();
                for (long end : boundaries) {
                    long next = elapsed + end - start;
                    FlowDto part = samples == null ? slice(raw, totalDuration, elapsed, next)
                            : samples.takeBefore(end, next == totalDuration, raw.getN());
                    recordSlice(forward, user, grant, locked, window.route(), nodeId, part,
                            Instant.ofEpochMilli(start).atZone(receivedAt.getZone()), receivedAt, billedTotals);
                    start = end;
                    elapsed = next;
                }
                if (grant != null) {
                    affected.add(String.valueOf(grant.getId()));
                }
            }
            return affected;
        });
    }

    private TreeSet<Long> billingBoundaries(FlowWindow window, ZonedDateTime receivedAt, Long... resetTimes) {
        TreeSet<Long> boundaries = new TreeSet<>(flowBillingHistory.rateBoundaries(window.route(), window.start(), window.end()));
        for (Long resetAt : resetTimes) {
            if (resetAt != null && resetAt > window.start() && resetAt < window.end()) {
                boundaries.add(resetAt);
            }
        }
        ZoneId zone = receivedAt.getZone();
        ZonedDateTime firstHour = receivedAt.truncatedTo(ChronoUnit.HOURS).minusHours(47);
        ZonedDateTime firstDay = receivedAt.toLocalDate().minusDays(3).atStartOfDay(zone);
        long dailyCutoff = firstDay.toInstant().toEpochMilli();
        if (dailyCutoff > window.start() && dailyCutoff < window.end()) {
            boundaries.add(dailyCutoff);
        }
        ZonedDateTime hour = Instant.ofEpochMilli(window.start()).atZone(zone).truncatedTo(ChronoUnit.HOURS).plusHours(1);
        if (hour.isBefore(firstHour)) {
            hour = firstHour;
        }
        while (hour.toInstant().toEpochMilli() < window.end()) {
            boundaries.add(hour.toInstant().toEpochMilli());
            hour = hour.plusHours(1);
        }
        for (ZonedDateTime day = firstDay.plusDays(1); day.toInstant().toEpochMilli() < window.end(); day = day.plusDays(1)) {
            long boundary = day.toInstant().toEpochMilli();
            if (boundary > window.start()) {
                boundaries.add(boundary);
            }
        }
        boundaries.add(window.end());
        return boundaries;
    }

    private record TrafficPoint(long at, long up, long down) {}

    private static final class TrafficSamples {
        private final List<TrafficPoint> points;
        private int position;

        private TrafficSamples(List<TrafficPoint> points) {
            this.points = points;
        }

        static TrafficSamples decode(FlowDto report, long offset) {
            Long start = report.getSampleStartMs();
            Long end = report.getSampledAtMs();
            if (report.getTrafficSamples() == null || start == null || start <= 0 || start > end
                    || report.getU() == null || report.getD() == null) {
                return null;
            }
            try {
                ByteBuffer bytes = ByteBuffer.wrap(Base64.getDecoder().decode(report.getTrafficSamples()));
                List<TrafficPoint> points = new ArrayList<>();
                long at = start;
                long remainingUp = report.getU();
                long remainingDown = report.getD();
                while (bytes.hasRemaining()) {
                    long delta = unsignedVarInt(bytes);
                    long up = unsignedVarInt(bytes);
                    long down = unsignedVarInt(bytes);
                    if ((points.isEmpty() != (delta == 0)) || delta > end - at
                            || up > remainingUp || down > remainingDown || (up == 0 && down == 0)) {
                        return null;
                    }
                    at += delta;
                    remainingUp -= up;
                    remainingDown -= down;
                    points.add(new TrafficPoint(at + offset, up, down));
                }
                return points.isEmpty() || remainingUp != 0 || remainingDown != 0 ? null : new TrafficSamples(points);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        private static long unsignedVarInt(ByteBuffer bytes) {
            long value = 0;
            for (int shift = 0; shift < 63 && bytes.hasRemaining(); shift += 7) {
                int next = Byte.toUnsignedInt(bytes.get());
                value |= (long) (next & 0x7F) << shift;
                if ((next & 0x80) == 0) {
                    return value;
                }
            }
            throw new IllegalArgumentException("无效的流量时间采样");
        }

        FlowDto takeBefore(long boundary, boolean last, String name) {
            long up = 0;
            long down = 0;
            while (position < points.size()) {
                TrafficPoint point = points.get(position);
                if (!last && point.at() >= boundary) {
                    break;
                }
                up += point.up();
                down += point.down();
                position++;
            }
            FlowDto slice = new FlowDto();
            slice.setN(name);
            slice.setU(up);
            slice.setD(down);
            return slice;
        }
    }

    static FlowDto slice(FlowDto report, long duration, long from, long to) {
        if (from == 0 && to == duration) {
            return report;
        }
        FlowDto slice = new FlowDto();
        slice.setN(report.getN());
        slice.setU(proportionalBytes(report.getU(), duration, from, to));
        slice.setD(proportionalBytes(report.getD(), duration, from, to));
        return slice;
    }

    // A node reports totals over the interval. Split them by elapsed time without losing remainder bytes.
    private static long proportionalBytes(long bytes, long duration, long from, long to) {
        BigInteger total = BigInteger.valueOf(bytes);
        BigInteger length = BigInteger.valueOf(duration);
        return total.multiply(BigInteger.valueOf(to)).divide(length)
                .subtract(total.multiply(BigInteger.valueOf(from)).divide(length)).longValueExact();
    }

    static FlowDto billSlice(FlowDto raw, FlowBillingHistory.Rate rate, Map<FlowBillingHistory.Rate, FlowDto> totals) {
        FlowDto previous = totals.get(rate);
        if (previous == null) {
            FlowDto billed = bill(raw, rate);
            totals.put(rate, raw);
            return billed;
        }
        FlowDto accumulated = new FlowDto();
        accumulated.setU(previous.getU() + raw.getU());
        accumulated.setD(previous.getD() + raw.getD());
        FlowDto before = bill(previous, rate);
        FlowDto after = bill(accumulated, rate);
        totals.put(rate, accumulated);
        after.setU(after.getU() - before.getU());
        after.setD(after.getD() - before.getD());
        return after;
    }

    private void recordSlice(Forward forward, User user, UserTunnel grant, Forward locked, FlowBillingHistory.Route route,
                             long nodeId, FlowDto raw, ZonedDateTime observedAt, ZonedDateTime receivedAt,
                             Map<FlowBillingHistory.Rate, FlowDto> billedTotals) {
        if (!observedAt.toLocalDate().isBefore(receivedAt.toLocalDate().minusDays(3))) {
            long rawBytes = raw.getU() + raw.getD();
            if (rawBytes > 0) {
                if (user != null) {
                    userDailyRawFlowService.recordRaw(forward.getUserId(), observedAt.toLocalDate().toString(), rawBytes);
                }
                nodeDailyRawFlowService.recordRaw(nodeId, observedAt.toLocalDate().toString(), rawBytes);
            }
        }
        if (user == null || (raw.getU() == 0 && raw.getD() == 0)) {
            return;
        }
        long sampledAt = observedAt.toInstant().toEpochMilli();
        boolean namedTunnel = route.tunnelId() != null;
        FlowBillingHistory.Rate rate = flowBillingHistory.at(
                namedTunnel ? FlowBillingHistory.Source.TUNNEL : FlowBillingHistory.Source.DEVICE_GROUP,
                namedTunnel ? Long.valueOf(route.tunnelId()) : route.inDeviceGroupId(), sampledAt, route.rate());
        FlowDto billed;
        try {
            billed = billSlice(raw, rate, billedTotals);
        } catch (ArithmeticException e) {
            log.warn("节点 {} 的流量换算超出范围: {}", nodeId, raw.getN());
            return;
        }
        long bytes = billed.getU() + billed.getD();
        if (bytes == 0) {
            return;
        }
        if (belongsToCycle(user.getLastFlowResetAt(), sampledAt)
                && !userService.update(null, FlowController.<User>cycleFlowIncrement(user.getId(), billed, sampledAt))) {
            throw new IllegalStateException("流量计数写入失败");
        }
        if (grant != null && belongsToCycle(grant.getLastFlowResetAt(), sampledAt)
                && !userTunnelService.update(null, FlowController.<UserTunnel>cycleFlowIncrement(grant.getId(), billed, sampledAt))) {
            throw new IllegalStateException("隧道流量计数写入失败");
        }
        if (locked != null && belongsToCycle(locked.getLastFlowResetAt(), sampledAt)
                && !forwardService.update(null, FlowController.<Forward>cycleFlowIncrement(locked.getId(), billed, sampledAt))) {
            throw new IllegalStateException("规则流量计数写入失败");
        }
        ZonedDateTime bucket = observedAt.truncatedTo(ChronoUnit.HOURS);
        if (!bucket.isBefore(receivedAt.truncatedTo(ChronoUnit.HOURS).minusHours(47))) {
            statisticsFlowMapper.addHourlyFlow(forward.getUserId(), bucket.toInstant().toEpochMilli(),
                    bucket.format(DateTimeFormatter.ofPattern("HH:mm")), bytes);
        }
    }

    private static boolean belongsToCycle(Long resetAt, long sample) {
        return resetAt == null || sample >= resetAt;
    }

    private boolean claimReport(FlowDto report) {
        String stream = report.getStreamId();
        Long sequence = report.getSequence();
        jdbc.update("INSERT INTO flow_stream_cursor (stream_id, last_sequence) VALUES (?, 0) "
                + "ON DUPLICATE KEY UPDATE last_sequence = last_sequence", stream);
        return jdbc.update("UPDATE flow_stream_cursor SET last_sequence = ? WHERE stream_id = ? AND last_sequence < ?",
                sequence, stream, sequence) == 1;
    }

    private static <T> UpdateWrapper<T> cycleFlowIncrement(Object id, FlowDto billed, long sampledAt) {
        String belongsToCycle = "COALESCE(last_flow_reset_at, 0) <= " + sampledAt;
        return new UpdateWrapper<T>().eq("id", id)
                .setSql("in_flow = CASE WHEN " + belongsToCycle + " THEN COALESCE(in_flow, 0) + " + billed.getD() + " ELSE in_flow END, "
                        + "out_flow = CASE WHEN " + belongsToCycle + " THEN COALESCE(out_flow, 0) + " + billed.getU() + " ELSE out_flow END");
    }

    private String[] parseServiceName(String serviceName) {
        return serviceName == null ? new String[0] : serviceName.split("_");
    }

    private String buildServiceName(String forwardId, String userId, String userTunnelId) {
        return forwardId + "_" + userId + "_" + userTunnelId;
    }
}
