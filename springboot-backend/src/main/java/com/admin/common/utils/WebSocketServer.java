package com.admin.common.utils;


import com.admin.common.dto.FluxNodeDto;
import com.admin.common.dto.NodeSettingsSnapshot;
import com.admin.common.lang.R;
import com.admin.entity.DeviceGroup;
import com.admin.entity.Node;
import com.admin.entity.NodeTrafficCycle;
import com.admin.entity.ViteConfig;
import com.admin.service.DeviceGroupService;
import com.admin.service.ForwardService;
import org.springframework.context.annotation.Lazy;
import com.admin.service.TaskQueueService;
import com.admin.service.NodeService;
import com.admin.service.NodeTrafficCycleService;
import com.admin.service.ViteConfigService;
import com.admin.service.impl.task.NodeSettingsSyncTaskHandler;
import com.admin.entity.User;
import com.admin.mapper.UserMapper;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import javax.annotation.Resource;
import javax.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.UUID;


@Slf4j
public class WebSocketServer extends TextWebSocketHandler {

    @Resource
    NodeService nodeService;

    @Resource
    UserMapper userMapper;

    @Resource
    NotificationUtil notificationUtil;

    @Resource
    DeviceGroupService deviceGroupService;

    @Resource
    ViteConfigService viteConfigService;

    @Resource
    OfflineRetainPolicy offlineRetainPolicy;

    /** 各节点最后一次上报的状态（带周期流量），离线时写进节点记录 */
    private static final java.util.Map<Long, String> lastNodeInfo = new java.util.concurrent.ConcurrentHashMap<>();

    @Lazy
    @Resource
    ForwardService forwardService;

    @Resource
    TaskQueueService taskQueueService;

    @Resource
    NodeSettingsSyncTaskHandler nodeSettingsSyncTaskHandler;

    @Resource
    NodeTrafficCycleService nodeTrafficCycleService;

    // 设备离线宽限期的延迟检查线程池：节点断线后若配置了宽限期，不立即标记离线，
    // 而是延迟到宽限期结束时才检查——如果期间节点已重连（nodeSessions 里能查到新会话），
    // 则跳过本次标记，避免网络抖动造成的短暂重连也触发"离线"通知
    private static final ScheduledExecutorService offlineCheckScheduler = Executors.newScheduledThreadPool(1);

    // 存储所有活跃的 WebSocket 连接（
    private static final CopyOnWriteArraySet<WebSocketSession> activeSessions = new CopyOnWriteArraySet<>();
    
    private static final ConcurrentHashMap<WebSocketSession, ProbeBatch> probeBatches = new ConcurrentHashMap<>();
    private final ScheduledExecutorService probeSender = Executors.newScheduledThreadPool(2);

    private static class ProbeBatch {
        final Object deliveryLock = new Object();
        final Map<Long, JSONObject> samples = new LinkedHashMap<>();
        boolean scheduled;
    }

    @PreDestroy
    void stopProbeSender() {
        probeSender.shutdownNow();
    }

    // 存储节点ID和对应的WebSocket session映射
    private static final ConcurrentHashMap<Long, WebSocketSession> nodeSessions = new ConcurrentHashMap<>();
    
    // 节点最近一次收到消息的时间（毫秒时间戳）：用于发现"设备已断电/断网但 TCP 连接没有正常关闭"的死连接，
    // 这种情况服务端收不到 close 事件，如果不主动检测，会一直把节点当作在线
    private static final ConcurrentHashMap<Long, Long> nodeLastSeen = new ConcurrentHashMap<>();

    // 未配置离线宽限期时使用的心跳超时
    private static final long NODE_HEARTBEAT_TIMEOUT_MILLIS = 20_000L;
    private static final long MIN_HEARTBEAT_GRACE_MILLIS = 3_000L;
    private static final long OFFLINE_WRITE_RETRY_SECONDS = 3L;
    private record OfflineTransition(long lastSeen, long graceMillis, long offlineTime, long graceRevision) {}
    private static final ConcurrentHashMap<Long, OfflineTransition> pendingOffline = new ConcurrentHashMap<>();
    private static final AtomicLong offlineGraceRevision = new AtomicLong();

    // 为每个session提供锁对象，防止并发发送消息
    private static final ConcurrentHashMap<String, Object> sessionLocks = new ConcurrentHashMap<>();
    
    // 存储等待响应的请求，key为requestId，value为CompletableFuture
    private static final ConcurrentHashMap<String, CompletableFuture<FluxNodeDto>> pendingRequests = new ConcurrentHashMap<>();
    
    // 缓存加密器实例，避免重复创建
    private static final ConcurrentHashMap<String, AESCrypto> cryptoCache = new ConcurrentHashMap<>();

    /**
     * 加密消息包装器
     */
    public static class EncryptedMessage {
        private boolean encrypted;
        private String data;
        private Long timestamp;

        // getters and setters
        public boolean isEncrypted() { return encrypted; }
        public void setEncrypted(boolean encrypted) { this.encrypted = encrypted; }
        public String getData() { return data; }
        public void setData(String data) { this.data = data; }
        public Long getTimestamp() { return timestamp; }
        public void setTimestamp(Long timestamp) { this.timestamp = timestamp; }
    }

    @Override
    public void handleTextMessage(WebSocketSession session, TextMessage message) {
        try {
            if (!"1".equals(session.getAttributes().get("type")) || StringUtils.isBlank(message.getPayload())) {
                return;
            }
            Long nodeId = Long.valueOf(session.getAttributes().get("id").toString());
            synchronized (nodeSessions) {
                if (nodeSessions.get(nodeId) != session) {
                    return;
                }
                nodeLastSeen.put(nodeId, System.currentTimeMillis());
            }
            String nodeSecret = (String) session.getAttributes().get("nodeSecret");
            String decryptedPayload = decryptMessageIfNeeded(message.getPayload(), nodeSecret);
            JSONObject payload = JSONObject.parseObject(decryptedPayload);
            if (payload == null) {
                return;
            }

            String requestId = payload.getString("requestId");
            if (requestId != null) {
                completeNodeCommand(requestId, payload);
                return;
            }
            if ("public_ips".equals(payload.getString("type"))) {
                String ips = NodeRegionLookup.publicIps(payload.getString("ipv4"), payload.getString("ipv6"));
                nodeService.recordPublicIps(nodeId, nodeSecret, ips.isEmpty() ? null : ips,
                        () -> nodeSessions.get(nodeId) == session);
                return;
            }
            if (!payload.containsKey("memory_usage")) {
                return;
            }

            sendToUser(session, "{\"type\":\"call\"}", nodeSecret);
            NodeProbeView.keepMetrics(payload);
            String info = withCycleTraffic(nodeId, payload);
            synchronized (nodeSessions) {
                if (nodeSessions.get(nodeId) != session) {
                    return;
                }
                lastNodeInfo.put(nodeId, info);
            }
            JSONObject event = new JSONObject();
            event.put("id", nodeId.toString());
            event.put("type", "info");
            event.put("data", info);
            event.put("version", session.getAttributes().get("nodeVersion"));
            String broadcast = null;
            JSONObject sample = new JSONObject();
            sample.put("id", nodeId.toString());
            sample.put("data", payload);
            sample.put("version", event.get("version"));
            for (WebSocketSession target : activeSessions) {
                ProbeBatch batch = probeBatches.get(target);
                if (batch != null) {
                    synchronized (batch) {
                        if (nodeSessions.get(nodeId) == session && probeBatches.get(target) == batch) {
                            batch.samples.put(nodeId, sample);
                            scheduleProbeBatch(target, batch);
                        }
                    }
                    continue;
                }
                if (target.isOpen() && canSeeNode(target, nodeId)) {
                    if (broadcast == null) broadcast = event.toJSONString();
                    boolean demo = Boolean.TRUE.equals(target.getAttributes().get("demo"));
                    sendToUser(target, demo ? DemoDataMasker.maskIps(broadcast) : broadcast);
                }
            }
        } catch (Exception e) {
            log.info("处理WebSocket消息时发生异常: {}", e.getMessage(), e);
        }
    }

    private void completeNodeCommand(String requestId, JSONObject response) {
        CompletableFuture<FluxNodeDto> future = pendingRequests.remove(requestId);
        if (future == null) {
            return;
        }
        FluxNodeDto result = new FluxNodeDto();
        String message = response.getString("message");
        Object data = response.get("data");
        if (data instanceof JSONObject) {
            result.setData((JSONObject) data);
        }
        if (message == null) {
            message = "PingResponse".equals(response.getString("type")) && result.getData() != null ? "OK" : "无响应消息";
        }
        result.setMsg(message);
        future.complete(result);
    }

    /**
     * 给节点上报的系统信息补上「周期流量」（cycle_upload / cycle_download / cycle_start），
     * 供节点状态页展示每月重置的流量；解析或统计失败时原样返回，不影响原有信息的转发
     */
    private String withCycleTraffic(Long nodeId, JSONObject info) {
        try {
            if (!info.containsKey("bytes_transmitted") || !info.containsKey("bytes_received")) {
                return info.toJSONString();
            }
            // 新版节点带上开机时间，用来区分服务器重启和统计范围变化（见 NodeTrafficCycleServiceImpl.delta）
            Long bootTime = info.containsKey("boot_time") ? info.getLong("boot_time") : null;
            NodeTrafficCycle cycle = nodeTrafficCycleService.record(nodeId,
                    info.getLongValue("bytes_transmitted"), info.getLongValue("bytes_received"), bootTime);
            info.put("cycle_upload", cycle.getUpBytes());
            info.put("cycle_download", cycle.getDownBytes());
            info.put("cycle_start", cycle.getCycleStart());
            return info.toJSONString();
        } catch (Exception e) {
            log.warn("统计节点周期流量失败: nodeId={}, {}", nodeId, e.getMessage());
            return info.toJSONString();
        }
    }

    /**
     * 尝试解密消息（如果需要）
     */
    private String decryptMessageIfNeeded(String payload, String nodeSecret) {
        if (payload == null || payload.trim().isEmpty()) {
            return payload;
        }

        try {
            // 尝试解析为加密消息格式
            EncryptedMessage encryptedMessage = JSON.parseObject(payload, EncryptedMessage.class);
            
            if (encryptedMessage.isEncrypted() && encryptedMessage.getData() != null) {
                // 获取或创建加密器
                AESCrypto crypto = getOrCreateCrypto(nodeSecret);
                if (crypto == null) {
                    log.info("收到加密消息但无法创建解密器，使用原始数据");
                    return payload;
                }
                
                // 解密数据
                String decryptedData = crypto.decryptString(encryptedMessage.getData());
                return decryptedData;
            }
        } catch (Exception e) {
            // 解析失败，可能是非加密格式，直接返回原始数据
            log.info("WebSocket消息未加密或解密失败，使用原始数据: {}", e.getMessage());
        }
        
        return payload;
    }

    /**
     * 加密消息（如果可能）
     */
    private static String encryptMessageIfPossible(String message, String nodeSecret) {
        if (message == null || nodeSecret == null) {
            return message;
        }

        try {
            AESCrypto crypto = getOrCreateCrypto(nodeSecret);
            if (crypto != null) {
                String encryptedData = crypto.encrypt(message);
                
                // 创建加密消息包装器
                JSONObject encryptedMessage = new JSONObject();
                encryptedMessage.put("encrypted", true);
                encryptedMessage.put("data", encryptedData);
                encryptedMessage.put("timestamp", System.currentTimeMillis());
                
                return encryptedMessage.toJSONString();
            }
        } catch (Exception e) {
            log.info("WebSocket消息加密失败，发送原始数据: {}", e.getMessage());
        }

        return message;
    }

    /**
     * 获取或创建加密器实例
     */
    private static AESCrypto getOrCreateCrypto(String secret) {
        if (secret == null || secret.isEmpty()) {
            return null;
        }
        return cryptoCache.computeIfAbsent(secret, AESCrypto::create);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try {
            if (!"1".equals(session.getAttributes().get("type"))) {
                if (Boolean.TRUE.equals(session.getAttributes().get("probeBatch"))) {
                    probeBatches.put(session, new ProbeBatch());
                }
                activeSessions.add(session);
                if (!isCurrentUserSession(session)) {
                    cleanupSession(session);
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                log.info("网页连接建立，sessionId: {}", session.getId());
                return;
            }

            Long nodeId = Long.valueOf(session.getAttributes().get("id").toString());
            String secret = (String) session.getAttributes().get("nodeSecret");
            String version = (String) session.getAttributes().get("nodeVersion");
            NodeSettingsSnapshot settings = (NodeSettingsSnapshot) session.getAttributes().get("nodeSettings");
            Node node;
            WebSocketSession previous;
            boolean wasOffline;
            synchronized (nodeSessions) {
                node = nodeService.getById(nodeId);
                if (node == null || secret == null || !secret.equals(node.getSecret())) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                wasOffline = !Integer.valueOf(1).equals(node.getStatus());
                Node update = new Node();
                update.setId(nodeId);
                update.setStatus(1);
                update.setVersion(version);
                // 新会话只使用本次上报，避免旧地址或旧版节点沿用上次的国旗。
                if (!nodeService.update(update, new UpdateWrapper<Node>().eq("id", nodeId).eq("secret", secret)
                        .set("public_ips", null))) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                    return;
                }
                if (settings == null) {
                    importLegacyProtocolSettings(nodeId, secret, session);
                } else if (settings.revision() > 0) {
                    nodeService.update(null, new UpdateWrapper<Node>().eq("id", nodeId).eq("secret", secret)
                            .lt("settings_revision", settings.revision())
                            .set("proxy", settings.proxy()).set("http", settings.http()).set("tls", settings.tls())
                            .set("socks", settings.socks()).set("ss", settings.ss())
                            .set("settings_revision", settings.revision()));
                } else if (Objects.equals(node.getSettingsRevision(), 0L)) {
                    // 新装节点没有协议配置。保留首次连接使用的代理，协议以面板为准。
                    NodeSettingsSnapshot desired = NodeSettingsSnapshot.from(node);
                    boolean syncProtocols = desired.http() != settings.http() || desired.tls() != settings.tls()
                            || desired.socks() != settings.socks() || desired.ss() != settings.ss();
                    nodeService.update(null, new UpdateWrapper<Node>().eq("id", nodeId).eq("secret", secret)
                            .eq("settings_revision", 0L).set("proxy", settings.proxy())
                            .set(syncProtocols, "settings_revision", 1L));
                }
                previous = nodeSessions.put(nodeId, session);
                pendingOffline.remove(nodeId);
                nodeLastSeen.put(nodeId, System.currentTimeMillis());
            }

            if (previous != null && previous != session) {
                closeNodeSession(previous, CloseStatus.NORMAL);
            }
            if (nodeSessions.get(nodeId) != session) {
                return;
            }
            // 地址变化可能需要同步多个转发任务，避免占用所有设备共用的会话锁。
            String sourceIp = (String) session.getAttributes().get("sourceIp");
            if (sourceIp != null) {
                nodeService.recordDetectedIp(nodeId, secret, sourceIp, () -> nodeSessions.get(nodeId) == session);
                if (nodeSessions.get(nodeId) != session) return;
                node.setDetectedIp(sourceIp);
            }
            if (settings != null) {
                CompletableFuture.runAsync(() -> reconcileNodeSettings(nodeId, session, settings.revision()));
            }

            node.setStatus(1);
            JSONObject event = new JSONObject();
            event.put("id", nodeId.toString());
            event.put("type", "status");
            event.put("data", 1);
            if (version != null) {
                event.put("version", version);
            }
            broadcastNodeMessage(nodeId, event.toJSONString());
            if (wasOffline) {
                notificationUtil.notifyDeviceStatus(node, true);
            }
            CompletableFuture.runAsync(() -> {
                if (nodeSessions.get(nodeId) == session) {
                    Set<Long> dispatched = Set.of();
                    try {
                        dispatched = forwardService.queueOnlineNodeForwards(nodeId);
                    } finally {
                        taskQueueService.retryByNodeId(nodeId, dispatched);
                    }
                }
            }).exceptionally(error -> {
                log.error("节点 {} 上线时扫描转发规则失败", nodeId, error);
                return null;
            });
        } catch (Exception e) {
            log.info("建立连接时发生异常: {}", e.getMessage(), e);
            closeNodeSession(session, CloseStatus.SERVER_ERROR);
        }
    }

    private void importLegacyProtocolSettings(Long nodeId, String secret, WebSocketSession session) {
        Node reported = new Node();
        reported.setHttp(protocolSetting(session, "http"));
        reported.setTls(protocolSetting(session, "tls"));
        reported.setSocks(protocolSetting(session, "socks"));
        reported.setSs(protocolSetting(session, "ss"));
        if (reported.getHttp() == null && reported.getTls() == null && reported.getSocks() == null && reported.getSs() == null) {
            return;
        }
        // An unversioned reconnect must not replace the desired settings of a pending restore.
        nodeService.update(reported, new UpdateWrapper<Node>().eq("id", nodeId).eq("secret", secret)
                .notExists("SELECT 1 FROM task_queue q WHERE q.task_type = '" + NodeSettingsSyncTaskHandler.TASK_TYPE
                        + "' AND q.dedup_key = CONCAT('', node.id) AND q.status = 'PENDING'"));
    }

    private Integer protocolSetting(WebSocketSession session, String name) {
        String value = (String) session.getAttributes().get(name);
        return value == null ? null : Integer.valueOf(value);
    }

    private void reconcileNodeSettings(Long nodeId, WebSocketSession session, long reportedRevision) {
        try {
            Node node = nodeService.getById(nodeId);
            if (node == null || nodeSessions.get(nodeId) != session) {
                return;
            }
            NodeSettingsSnapshot desired = NodeSettingsSnapshot.from(node);
            if (desired.revision() > reportedRevision) {
                nodeSettingsSyncTaskHandler.queue(nodeId);
            }
        } catch (RuntimeException e) {
            log.warn("节点 {} 重连后同步设置失败", nodeId, e);
        }
    }

    public static R pushNodeSettings(Long nodeId, NodeSettingsSnapshot settings) {
        WebSocketSession session = nodeSessions.get(nodeId);
        if (session != null && session.isOpen() && settings.equals(session.getAttributes().get("nodeSettings"))) {
            return R.ok();
        }
        FluxNodeDto result = send_msg(nodeId, settings.commandPayload(), "SetNodeSettings", 15);
        return "OK".equals(result.getMsg()) ? R.ok() : R.err(Objects.toString(result.getMsg(), "节点未返回设置同步结果"));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessionLocks.remove(session.getId());
        if ("1".equals(session.getAttributes().get("type"))) {
            Long nodeId = Long.valueOf(session.getAttributes().get("id").toString());
            handleNodeSessionGone(nodeId, session);
        } else {
            cleanupSession(session);
        }
    }

    public void revokeNodeSession(Long nodeId, String previousSecret) {
        WebSocketSession session;
        synchronized (nodeSessions) {
            session = nodeSessions.get(nodeId);
        }
        if (session != null && Objects.equals(previousSecret, session.getAttributes().get("nodeSecret"))) {
            handleNodeSessionGone(nodeId, session);
            closeNodeSession(session, CloseStatus.POLICY_VIOLATION);
        }
    }

    private static void closeNodeSession(WebSocketSession session, CloseStatus status) {
        sessionLocks.remove(session.getId());
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (Exception e) {
            log.info("关闭节点连接失败 [sessionId={}]: {}", session.getId(), e.getMessage());
        }
    }

    private boolean handleNodeSessionGone(Long nodeId, WebSocketSession session) {
        if (nodeSessions.get(nodeId) != session) {
            return false;
        }
        long revision = offlineGraceRevision.get();
        return handleNodeSessionGone(nodeId, session, null, configuredGraceMillis(nodeId), revision);
    }

    /** 只处理当前连接；宽限期从最后一次心跳开始计算。 */
    private boolean handleNodeSessionGone(Long nodeId, WebSocketSession session, Long observedLastSeen,
                                          long graceMillis, long revision) {
        OfflineTransition transition;
        synchronized (nodeSessions) {
            Long lastSeen = nodeLastSeen.get(nodeId);
            if ((observedLastSeen != null && !observedLastSeen.equals(lastSeen))
                    || !nodeSessions.remove(nodeId, session)) {
                return false;
            }
            nodeLastSeen.remove(nodeId);
            long now = System.currentTimeMillis();
            long basis = lastSeen == null ? now : lastSeen;
            transition = new OfflineTransition(basis, graceMillis,
                    now + Math.max(0L, graceMillis - (now - basis)), revision);
            pendingOffline.put(nodeId, transition);
        }
        sessionLocks.remove(session.getId());
        scheduleOfflineTransition(nodeId, transition);
        return true;
    }

    private void scheduleOfflineTransition(Long nodeId, OfflineTransition transition) {
        long delay = transition.offlineTime() - System.currentTimeMillis();
        if (delay <= 0) {
            markNodeOffline(nodeId, transition);
        } else {
            offlineCheckScheduler.schedule(() -> markNodeOffline(nodeId, transition), delay, TimeUnit.MILLISECONDS);
        }
    }

    private void refreshOfflineTransition(Long nodeId, OfflineTransition transition) {
        long revision = offlineGraceRevision.get();
        if (transition.graceRevision() == revision || pendingOffline.get(nodeId) != transition) {
            return;
        }
        long grace = configuredGraceMillis(nodeId);
        long now = System.currentTimeMillis();
        long deadline = grace == transition.graceMillis() ? transition.offlineTime()
                : now + Math.max(0L, grace - (now - transition.lastSeen()));
        OfflineTransition updated = new OfflineTransition(transition.lastSeen(), grace, deadline, revision);
        synchronized (nodeSessions) {
            if (!pendingOffline.replace(nodeId, transition, updated)) {
                return;
            }
        }
        scheduleOfflineTransition(nodeId, updated);
    }

    private long configuredGraceMillis(Long nodeId) {
        long seconds = resolveOfflineGraceSeconds(nodeId);
        return seconds <= 0 ? 0L : Math.max(MIN_HEARTBEAT_GRACE_MILLIS,
                TimeUnit.SECONDS.toMillis(seconds));
    }

    /** 无关闭通知的半开连接按配置检测；未设置宽限期时保留默认心跳超时。 */
    @Scheduled(fixedRate = 1000)
    public void checkNodeHeartbeat() {
        pendingOffline.forEach(this::refreshOfflineTransition);
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<Long, WebSocketSession> entry : nodeSessions.entrySet()) {
            Long nodeId = entry.getKey();
            WebSocketSession session = entry.getValue();
            if (!session.isOpen()) {
                handleNodeSessionGone(nodeId, session);
                continue;
            }
            Long lastSeen = nodeLastSeen.get(nodeId);
            if (lastSeen == null || now - lastSeen < MIN_HEARTBEAT_GRACE_MILLIS) {
                continue;
            }
            long revision = offlineGraceRevision.get();
            long grace = configuredGraceMillis(nodeId);
            long timeout = grace == 0 ? NODE_HEARTBEAT_TIMEOUT_MILLIS : grace;
            if (now - lastSeen >= timeout && handleNodeSessionGone(nodeId, session, lastSeen, timeout, revision)) {
                log.info("节点 {} 心跳超时，关闭连接", nodeId);
                offlineCheckScheduler.execute(() -> closeNodeSession(session, CloseStatus.NORMAL));
            }
        }
    }

    // 将节点标记为离线：更新状态、广播给管理端、发送离线通知
    private void markNodeOffline(Long nodeId, OfflineTransition transition) {
        if (transition.graceRevision() != offlineGraceRevision.get()) {
            refreshOfflineTransition(nodeId, transition);
            return;
        }
        Node node;
        long offlineTime = transition.offlineTime();
        try {
            synchronized (nodeSessions) {
                if (pendingOffline.get(nodeId) != transition || nodeSessions.containsKey(nodeId)) {
                    return;
                }
                node = nodeService.getById(nodeId);
                String lastInfo = lastNodeInfo.get(nodeId);
                if (node != null && !nodeService.update(null, new UpdateWrapper<Node>().eq("id", nodeId)
                        .set("status", 0).set("offline_time", offlineTime)
                        .set(lastInfo != null, "last_info", lastInfo))) {
                    throw new IllegalStateException("离线状态更新未写入");
                }
                pendingOffline.remove(nodeId);
                lastNodeInfo.remove(nodeId);
            }
        } catch (RuntimeException e) {
            log.warn("节点 {} 离线状态保存失败，将重试: {}", nodeId, e.getMessage());
            if (pendingOffline.get(nodeId) == transition) {
                offlineCheckScheduler.schedule(() -> markNodeOffline(nodeId, transition), OFFLINE_WRITE_RETRY_SECONDS, TimeUnit.SECONDS);
            }
            return;
        }

        if (node == null || nodeSessions.containsKey(nodeId)) {
            return;
        }
        try {
            node.setStatus(0);
            node.setOfflineTime(offlineTime);
            log.info("节点 {} 状态更新为离线成功", nodeId);
            JSONObject res = new JSONObject();
            res.put("id", nodeId.toString());
            res.put("type", "status");
            res.put("data", 0);
            long retainSeconds = offlineRetainPolicy.retainSeconds(nodeId);
            if (retainSeconds >= 0) {
                res.put("retainedUntil", offlineTime + retainSeconds * 1000L);
            }
            broadcastNodeMessage(nodeId, res.toJSONString());
            notificationUtil.notifyDeviceStatus(node, false);
        } catch (Exception e) {
            log.info("标记节点 {} 离线时发生异常: {}", nodeId, e.getMessage(), e);
        }
    }

    /**
     * 解析从节点最后一次心跳起等待多久才标记离线（秒）：优先取绑定该节点的设备组自定义设置，
     * 未启用自定义则取全局默认设置；全局默认也未启用时返回 0（不延迟，立即标记，与旧行为一致）。
     */
    private long resolveOfflineGraceSeconds(Long nodeId) {
        try {
            List<DeviceGroup> groups = deviceGroupService.list(new QueryWrapper<DeviceGroup>().eq("node_id", nodeId));
            for (DeviceGroup group : groups) {
                if (group.getOfflineGraceEnabled() != null && group.getOfflineGraceEnabled() == 1
                        && group.getOfflineGraceSeconds() != null && group.getOfflineGraceSeconds() > 0) {
                    return group.getOfflineGraceSeconds();
                }
            }

            ViteConfig enabledConfig = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "device_offline_grace_enabled"));
            if (enabledConfig == null || !"true".equals(enabledConfig.getValue())) {
                return 0;
            }
            ViteConfig secondsConfig = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "device_offline_grace_seconds"));
            if (secondsConfig == null || StringUtils.isBlank(secondsConfig.getValue())) {
                return 0;
            }
            return Long.parseLong(secondsConfig.getValue());
        } catch (Exception e) {
            log.info("解析节点 {} 离线宽限期失败，回退为立即标记离线: {}", nodeId, e.getMessage());
            return 0;
        }
    }

    // 点对点发送消息
    @SneakyThrows
    public static void sendToUser(WebSocketSession socketSession, String message) {
        sendToUser(socketSession, message, null);
    }

    // 点对点发送消息（支持加密）
    @SneakyThrows
    public static void sendToUser(WebSocketSession socketSession, String message, String nodeSecret) {
        if (socketSession != null && socketSession.isOpen()) {
            String sessionId = socketSession.getId();
            Object lock = sessionLocks.computeIfAbsent(sessionId, k -> new Object());
            
            synchronized (lock) {
                try {
                    if (socketSession.isOpen()) {
                        // 如果是节点连接且有密钥，尝试加密消息
                        String finalMessage = message;
                        if (nodeSecret != null && !nodeSecret.isEmpty()) {
                            String type = (String) socketSession.getAttributes().get("type");
                            if ("1".equals(type)) { // 节点连接
                                finalMessage = encryptMessageIfPossible(message, nodeSecret);
                            }
                        }
                        socketSession.sendMessage(new TextMessage(finalMessage));
                    }
                } catch (Exception e) {
                    log.info("发送WebSocket消息失败 [sessionId={}]: {}", sessionId, e.getMessage());
                    if ("1".equals(socketSession.getAttributes().get("type"))) {
                        offlineCheckScheduler.execute(() -> closeNodeSession(socketSession, CloseStatus.SERVER_ERROR));
                    } else {
                        cleanupSession(socketSession);
                    }
                }
            }
        } else {
            cleanupSession(socketSession);
        }
    }
    
    /**
     * 清理失效的网页会话。节点映射由离线状态流程移除。
     */
    private static void cleanupSession(WebSocketSession session) {
        if (session == null) return;
        
        String sessionId = session.getId();
        
        // 清理session锁
        sessionLocks.remove(sessionId);
        
        activeSessions.remove(session);
        probeBatches.remove(session);
    }

    // Called with the batch monitor held. Each viewer has at most one scheduled or active sender.
    private void scheduleProbeBatch(WebSocketSession session, ProbeBatch batch) {
        if (batch.scheduled) return;
        batch.scheduled = true;
        probeSender.schedule(() -> flushProbeBatch(session, batch), 100, TimeUnit.MILLISECONDS);
    }

    private void flushProbeBatch(WebSocketSession session, ProbeBatch batch) {
        try {
            synchronized (batch.deliveryLock) {
                Map<Long, JSONObject> samples;
                synchronized (batch) {
                    if (batch.samples.isEmpty()) return;
                    samples = new LinkedHashMap<>(batch.samples);
                    batch.samples.clear();
                }
                if (probeBatches.get(session) != batch || !session.isOpen()) return;
                List<JSONObject> visible = samples.entrySet().stream()
                        .filter(entry -> canSeeNode(session, entry.getKey()))
                        .map(Map.Entry::getValue).toList();
                if (!visible.isEmpty()) sendProbeSamples(session, visible);
            }
        } finally {
            synchronized (batch) {
                batch.scheduled = false;
                if (!batch.samples.isEmpty() && probeBatches.get(session) == batch && session.isOpen()) {
                    scheduleProbeBatch(session, batch);
                }
            }
        }
    }

    private void sendProbeSamples(WebSocketSession session, List<JSONObject> samples) {
        JSONObject message = new JSONObject();
        message.put("type", "infoBatch");
        message.put("data", samples);
        String frame = message.toJSONString();
        sendToUser(session, Boolean.TRUE.equals(session.getAttributes().get("demo")) ? DemoDataMasker.maskIps(frame) : frame);
    }

    /** 节点消息只发给能看到这个节点的连接：普通用户不该收到隐藏节点和别人的自建节点 */
    private void broadcastNodeMessage(Long nodeId, String message) {
        for (WebSocketSession session : activeSessions) {
            ProbeBatch batch = probeBatches.get(session);
            if (batch != null) {
                synchronized (batch.deliveryLock) {
                    JSONObject pending;
                    synchronized (batch) {
                        pending = batch.samples.remove(nodeId);
                    }
                    if (probeBatches.get(session) == batch && canSeeNode(session, nodeId)) {
                        if (pending != null) sendProbeSamples(session, List.of(pending));
                        sendToUser(session, message);
                    }
                }
                continue;
            }
            if (canSeeNode(session, nodeId)) {
                sendToUser(session, message);
            }
        }
    }

    /**
     * 网页连接是否可以继续：账号要存在且没被管理员禁用，角色和演示状态要和连接时一致，规则与 HTTP 的 ReadOnlyInterceptor 相同。
     * 到期停用的账号可以登录续费，不在此列。
     */
    public static boolean canKeepUserSession(User user, Integer roleId, boolean demo) {
        if (user == null || User.disabledByAdmin(user)) {
            return false;
        }
        boolean demoAccount = Integer.valueOf(1).equals(user.getDemoMode());
        if (demo) {
            return demoAccount && Objects.equals(user.getRoleId(), roleId);
        }
        return !Integer.valueOf(0).equals(roleId) || (Integer.valueOf(0).equals(user.getRoleId()) && !demoAccount);
    }

    /** 连接建立后可以开很久，账号被封禁或取消管理员后要主动断开；断开后前端重连，握手时按最新状态判断 */
    @Scheduled(fixedRate = 60000)
    public void revalidateUserSessions() {
        for (WebSocketSession session : activeSessions) {
            try {
                if (!isCurrentUserSession(session)) {
                    log.info("账号状态已变化，断开网页连接，sessionId: {}", session.getId());
                    session.close(CloseStatus.POLICY_VIOLATION);
                    cleanupSession(session);
                }
            } catch (Exception e) {
                // 查询失败时不断开，下一轮再判断，避免数据库抖动把所有人踢下线
                log.warn("复查网页连接失败: {}", e.getMessage());
            }
        }
    }

    private boolean isCurrentUserSession(WebSocketSession session) {
        Object id = session.getAttributes().get("id");
        Object roleId = session.getAttributes().get("roleId");
        boolean demo = Boolean.TRUE.equals(session.getAttributes().get("demo"));
        User user = id == null ? null : userMapper.selectById(Long.valueOf(id.toString()));
        return canKeepUserSession(user, roleId instanceof Integer ? (Integer) roleId : null, demo)
                && Objects.equals(user.getSessionVersion(), session.getAttributes().get("sessionVersion"));
    }

    public static void revokeUserSessions(Long userId, String currentVersion) {
        for (WebSocketSession session : activeSessions) {
            if (Objects.equals(userId, session.getAttributes().get("id"))
                    && !Objects.equals(currentVersion, session.getAttributes().get("sessionVersion"))) {
                try {
                    session.close(CloseStatus.POLICY_VIOLATION);
                } catch (Exception e) {
                    log.warn("关闭已撤销的网页连接失败: {}", session.getId(), e);
                } finally {
                    cleanupSession(session);
                }
            }
        }
    }

    boolean canSeeNode(WebSocketSession session, Long nodeId) {
        Object roleId = session.getAttributes().get("roleId");
        if (Integer.valueOf(0).equals(roleId)) {
            return true;
        }
        Object userId = session.getAttributes().get("id");
        if (userId == null) {
            return false;
        }
        return visibleNodes(Integer.valueOf(userId.toString())).contains(nodeId);
    }

    /** 节点持续上报系统信息，每条都查库太重，按用户缓存一小段时间；权限变化最多延迟这么久生效 */
    private java.util.Set<Long> visibleNodes(Integer userId) {
        long now = System.currentTimeMillis();
        VisibleNodes cached = visibleNodesCache.get(userId);
        if (cached != null && now - cached.loadedAt < VISIBLE_NODES_TTL_MILLIS) {
            return cached.nodeIds;
        }
        java.util.Set<Long> nodeIds;
        try {
            nodeIds = nodeService.getVisibleNodeIds(userId);
        } catch (Exception e) {
            log.warn("查询用户 {} 可见节点失败: {}", userId, e.getMessage());
            nodeIds = java.util.Collections.emptySet();
        }
        visibleNodesCache.put(userId, new VisibleNodes(now, nodeIds));
        return nodeIds;
    }

    private static final long VISIBLE_NODES_TTL_MILLIS = 30_000L;
    private static final ConcurrentHashMap<Integer, VisibleNodes> visibleNodesCache = new ConcurrentHashMap<>();

    private static final class VisibleNodes {
        private final long loadedAt;
        private final java.util.Set<Long> nodeIds;

        private VisibleNodes(long loadedAt, java.util.Set<Long> nodeIds) {
            this.loadedAt = loadedAt;
            this.nodeIds = nodeIds;
        }
    }

    // 广播消息
    public static void broadcastProbeVisibilityAfterCommit() {
        afterCommit(() -> {
            visibleNodesCache.clear();
            broadcastMessage("{\"type\":\"deviceGroupVisibilityChanged\"}");
        });
    }

    public static void broadcastAfterCommit(String message) {
        afterCommit(() -> broadcastMessage(message));
    }

    public static void offlineConfigChangedAfterCommit(boolean graceChanged) {
        afterCommit(() -> {
            if (graceChanged) {
                offlineGraceRevision.incrementAndGet();
            }
            broadcastMessage("{\"type\":\"deviceOfflineConfigChanged\"}");
        });
    }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    public static void broadcastMessage(String message) {
        for (WebSocketSession session : activeSessions) {
            sendToUser(session, message);
        }
    }

    /**
     * 定时给所有管理端（网页）连接发一个 WebSocket Ping 帧。
     * <p>
     * 管理端连接大多经过 nginx 等反向代理，代理通常有几十秒的空闲超时——如果这段时间内双向都没有
     * 数据流动，代理会直接把底层 TCP 连接悄悄断掉，浏览器这边既收不到 close 事件也不会报错，
     * WebSocket 对象会一直"看起来还开着"，页面就停在断线前最后一次收到的节点状态，只有手动刷新
     * （重新拉取数据、建立新连接）才会恢复。定时发送 Ping：一是维持连接不被代理判定为空闲，
     * 二是如果连接其实已经死了，发送会立即抛异常，借此机会尽快清理失效会话；同时给底层连接制造一次
     * 真实的收发，让代理/浏览器更快感知到连接已断，从而触发前端已有的断线重连逻辑。
     * </p>
     */
    @Scheduled(fixedRate = 10000)
    public void pingActiveSessions() {
        for (WebSocketSession session : activeSessions) {
            if (!session.isOpen()) {
                cleanupSession(session);
                continue;
            }
            String sessionId = session.getId();
            Object lock = sessionLocks.computeIfAbsent(sessionId, k -> new Object());
            synchronized (lock) {
                try {
                    if (session.isOpen()) {
                        session.sendMessage(new PingMessage());
                    }
                } catch (Exception e) {
                    log.info("发送心跳失败，清理会话 [sessionId={}]: {}", sessionId, e.getMessage());
                    cleanupSession(session);
                }
            }
        }
    }



    public static boolean hasOpenNodeSession(Long nodeId) {
        WebSocketSession session = nodeSessions.get(nodeId);
        return session != null && session.isOpen();
    }

    public static boolean hasReportedOnlineNode(Long nodeId) {
        synchronized (nodeSessions) {
            OfflineTransition transition = pendingOffline.get(nodeId);
            return hasOpenNodeSession(nodeId) || (transition != null && System.currentTimeMillis() < transition.offlineTime());
        }
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void clearStaleNodeStatuses() {
        synchronized (nodeSessions) {
            java.util.Set<Long> connected = new java.util.HashSet<>(nodeSessions.keySet());
            connected.addAll(pendingOffline.keySet());
            try {
                nodeService.update(null, new UpdateWrapper<Node>().eq("status", 1)
                        .notIn(!connected.isEmpty(), "id", connected)
                        .set("status", 0).set("offline_time", System.currentTimeMillis()));
            } catch (RuntimeException e) {
                log.warn("启动时校正节点在线状态失败", e);
            }
        }
    }

    public static FluxNodeDto send_msg(Long node_id, Object msg, String type) {
        return send_msg(node_id, msg, type, 10);
    }

    /**
     * @param timeoutSeconds 等待节点响应的最长时间；耗时较长的诊断命令（如 Traceroute）需要比默认 10 秒更长的窗口
     */
    public static FluxNodeDto send_msg(Long node_id, Object msg, String type, int timeoutSeconds) {
        WebSocketSession nodeSession = nodeSessions.get(node_id);

        if (nodeSession == null) {
            log.info("发送消息失败：节点 {} 不在线或会话不存在", node_id);
            FluxNodeDto result = new FluxNodeDto();
            result.setMsg("节点不在线");
            return result;
        }

        if (!nodeSession.isOpen()) {
            log.info("发送消息失败：节点 {} 连接已断开", node_id);
            FluxNodeDto result = new FluxNodeDto();
            result.setMsg("节点连接已断开");
            return result;
        }

        // 生成唯一的请求ID
        String requestId = UUID.randomUUID().toString();
        
        // 创建CompletableFuture用于等待响应
        CompletableFuture<FluxNodeDto> future = new CompletableFuture<>();
        pendingRequests.put(requestId, future);
        
        // 获取节点密钥用于加密
        String nodeSecret = (String) nodeSession.getAttributes().get("nodeSecret");

        try {
            JSONObject data = new JSONObject();
            data.put("type", type);
            data.put("data", msg);
            data.put("requestId", requestId);
            sendToUser(nodeSession, data.toJSONString(), nodeSecret);
            FluxNodeDto result = future.get(timeoutSeconds, TimeUnit.SECONDS);
            
            log.info("成功发送消息到节点 {} 并收到响应: {}", node_id, result.getMsg());
            return result;
            
        } catch (Exception e) {
            // 清理请求和映射关系
            pendingRequests.remove(requestId);

            FluxNodeDto result = new FluxNodeDto();
            if (e instanceof java.util.concurrent.TimeoutException) {
                result.setMsg("等待响应超时");
                log.info("节点 {} 响应超时，可能存在连接问题", node_id);
            } else {
                result.setMsg("发送消息失败: " + e.getMessage());
                log.info("发送消息到节点 {} 失败: {}", node_id, e.getMessage(), e);
            }
            return result;
        }
    }

    
}
