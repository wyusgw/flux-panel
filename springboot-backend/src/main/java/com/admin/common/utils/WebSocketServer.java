package com.admin.common.utils;


import com.admin.common.dto.GostConfigDto;
import com.admin.common.dto.GostDto;
import com.admin.common.task.CheckGostConfigAsync;
import com.admin.entity.DeviceGroup;
import com.admin.entity.Node;
import com.admin.entity.NodeTrafficCycle;
import com.admin.entity.ViteConfig;
import com.admin.service.DeviceGroupService;
import com.admin.service.TaskQueueService;
import com.admin.service.NodeService;
import com.admin.service.NodeTrafficCycleService;
import com.admin.service.ViteConfigService;
import com.admin.entity.User;
import com.admin.mapper.UserMapper;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import javax.annotation.Resource;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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

    @Resource
    TaskQueueService taskQueueService;

    @Resource
    NodeTrafficCycleService nodeTrafficCycleService;

    // 设备离线宽限期的延迟检查线程池：节点断线后若配置了宽限期，不立即标记离线，
    // 而是延迟到宽限期结束时才检查——如果期间节点已重连（nodeSessions 里能查到新会话），
    // 则跳过本次标记，避免网络抖动造成的短暂重连也触发"离线"通知
    private static final ScheduledExecutorService offlineCheckScheduler = Executors.newScheduledThreadPool(1);

    // 存储所有活跃的 WebSocket 连接（
    private static final CopyOnWriteArraySet<WebSocketSession> activeSessions = new CopyOnWriteArraySet<>();
    
    // 存储节点ID和对应的WebSocket session映射
    private static final ConcurrentHashMap<Long, WebSocketSession> nodeSessions = new ConcurrentHashMap<>();
    
    // 节点最近一次收到消息的时间（毫秒时间戳）：用于发现"设备已断电/断网但 TCP 连接没有正常关闭"的死连接，
    // 这种情况服务端收不到 close 事件，如果不主动检测，会一直把节点当作在线
    private static final ConcurrentHashMap<Long, Long> nodeLastSeen = new ConcurrentHashMap<>();

    // 节点上报间隔约 2~3 秒；超过这个时间没收到任何消息就认为连接已死
    private static final long NODE_HEARTBEAT_TIMEOUT_MILLIS = 20_000L;

    // 为每个session提供锁对象，防止并发发送消息
    private static final ConcurrentHashMap<String, Object> sessionLocks = new ConcurrentHashMap<>();
    
    // 存储等待响应的请求，key为requestId，value为CompletableFuture
    private static final ConcurrentHashMap<String, CompletableFuture<GostDto>> pendingRequests = new ConcurrentHashMap<>();
    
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

    //接受客户端消息
    @Override
    public void handleTextMessage(WebSocketSession session, TextMessage message) {
        try {
            if (StringUtils.isNoneBlank(message.getPayload())) {
                
                String id = session.getAttributes().get("id").toString();
                String type = session.getAttributes().get("type").toString();
                String nodeSecret = (String) session.getAttributes().get("nodeSecret");

                if (Objects.equals(type, "1")) {
                    nodeLastSeen.put(Long.valueOf(id), System.currentTimeMillis());
                }

                // 尝试解密消息
                String decryptedPayload = decryptMessageIfNeeded(message.getPayload(), nodeSecret);

                if (decryptedPayload.contains("memory_usage")){
                    // 先发送确认消息
                    sendToUser(session, "{\"type\":\"call\"}", nodeSecret);
                }else if (decryptedPayload.contains("requestId")) {
                    log.info("收到消息: {}", decryptedPayload);
                    // 处理命令响应消息
                    try {
                        JSONObject responseJson = JSONObject.parseObject(decryptedPayload);
                        String requestId = responseJson.getString("requestId");
                        String responseMessage = responseJson.getString("message");
                        String responseType = responseJson.getString("type");
                        JSONObject responseData = responseJson.getJSONObject("data");
                        
                        if (requestId != null) {
                            CompletableFuture<GostDto> future = pendingRequests.remove(requestId);

                            if (future != null) {
                                GostDto result = new GostDto();
                                
                                // 根据响应类型处理不同的数据
                                if ("PingResponse".equals(responseType) && responseData != null) {
                                    // 特殊处理ping响应，将完整的响应数据返回
                                    result.setMsg(responseMessage != null ? responseMessage : "OK");
                                    result.setData(responseData); // 保存ping详细结果
                                } else {
                                    // 其他类型的响应
                                    result.setMsg(responseMessage != null ? responseMessage : "无响应消息");
                                    if (responseData != null) {
                                        result.setData(responseData);
                                    }
                                }
                                
                                future.complete(result);
                            }
                        }
                    } catch (Exception e) {
                        log.info("处理响应消息失败: {}", e.getMessage(), e);
                    }
                } else {
                    log.info("收到消息: {}", decryptedPayload);
                }

                // 如果是节点类型，转发消息给其他会话
                if (Objects.equals(type, "1")) {
                    String info = withCycleTraffic(id, decryptedPayload);
                    // 记住最后一次上报的状态，离线时存下来供「设备离线保留期」使用
                    try {
                        lastNodeInfo.put(Long.valueOf(id), info);
                    } catch (NumberFormatException ignored) {
                        // 节点 ID 不是数字时不记录
                    }
                    JSONObject jsonObject = new JSONObject();
                    jsonObject.put("id", id);
                    jsonObject.put("type", "info");
                    jsonObject.put("data", info);
                    String broadcastMessage = jsonObject.toJSONString();
                    
                    // 异步处理广播消息，避免阻塞当前线程
                    for (WebSocketSession targetSession : activeSessions) {
                        if (targetSession != null && targetSession.isOpen() && !targetSession.equals(session)
                                && canSeeNode(targetSession, Long.valueOf(id))) {
                            // 演示账号的探针页同样不能看到节点 IP
                            boolean demo = Boolean.TRUE.equals(targetSession.getAttributes().get("demo"));
                            sendToUser(targetSession, demo ? DemoDataMasker.maskIps(broadcastMessage) : broadcastMessage, null);
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.info("处理WebSocket消息时发生异常: {}", e.getMessage(), e);
        }
    }

    /**
     * 给节点上报的系统信息补上「周期流量」（cycle_upload / cycle_download / cycle_start），
     * 供节点状态页展示每月重置的流量；解析或统计失败时原样返回，不影响原有信息的转发
     */
    private String withCycleTraffic(String nodeId, String payload) {
        try {
            JSONObject info = JSONObject.parseObject(payload);
            if (info == null || !info.containsKey("bytes_transmitted") || !info.containsKey("bytes_received")) {
                return payload;
            }
            // 新版节点带上开机时间，用来区分服务器重启和统计范围变化（见 NodeTrafficCycleServiceImpl.delta）
            Long bootTime = info.containsKey("boot_time") ? info.getLong("boot_time") : null;
            NodeTrafficCycle cycle = nodeTrafficCycleService.record(Long.valueOf(nodeId),
                    info.getLongValue("bytes_transmitted"), info.getLongValue("bytes_received"), bootTime);
            info.put("cycle_upload", cycle.getUpBytes());
            info.put("cycle_download", cycle.getDownBytes());
            info.put("cycle_start", cycle.getCycleStart());
            return info.toJSONString();
        } catch (Exception e) {
            log.warn("统计节点周期流量失败: nodeId={}, {}", nodeId, e.getMessage());
            return payload;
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

    // 建立连接
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        try {
            String id = session.getAttributes().get("id").toString();
            String type = session.getAttributes().get("type").toString();
            
            if (!Objects.equals(type, "1")) {
                // 网页管理员连接
                activeSessions.add(session);
                log.info("管理员连接建立，sessionId: {}", session.getId());
            } else {
                // 客户端节点连接
                Long nodeId = Long.valueOf(id);
                String version = (String) session.getAttributes().get("nodeVersion");
                String http = (String) session.getAttributes().get("http");
                String tls = (String) session.getAttributes().get("tls");
                String socks = (String) session.getAttributes().get("socks");
                String ss = (String) session.getAttributes().get("ss");
                
                log.info("节点 {} 尝试连接，开始处理连接逻辑", nodeId);
                
                // 检查是否已有该节点的连接，如果有则记录日志但直接覆盖
                WebSocketSession existingSession = nodeSessions.get(nodeId);
                if (existingSession != null && existingSession.isOpen()) {
                    log.info("节点 {} 已有连接存在: {}，新连接将覆盖旧连接", nodeId, existingSession.getId());
                    // 清理旧连接的锁对象
                    sessionLocks.remove(existingSession.getId());
                }
                
                // 直接覆盖会话映射（不主动关闭旧连接，让它自然断开）
                nodeSessions.put(nodeId, session);
                nodeLastSeen.put(nodeId, System.currentTimeMillis());
                
                // 如果有旧连接，在覆盖映射后主动关闭它
                if (existingSession != null && existingSession.isOpen()) {
                    try {
                        log.info("主动关闭节点 {} 的旧连接: {}", nodeId, existingSession.getId());
                        existingSession.close();
                    } catch (Exception e) {
                        log.info("关闭节点 {} 旧连接失败: {}", nodeId, e.getMessage());
                    }
                }
                
                // 更新节点状态为在线
                Node node = nodeService.getById(nodeId);
                if (node != null) {
                    // 更新状态和版本信息
                    node.setStatus(1);
                    if (version != null) {
                        node.setVersion(version);
                    }
                    if (http != null) {
                        node.setHttp(Integer.parseInt(http));
                    }
                    if (tls != null) {
                        node.setTls(Integer.parseInt(tls));
                    }
                    if (socks != null) {
                        node.setSocks(Integer.parseInt(socks));
                    }
                    if (ss != null) {
                        node.setSs(Integer.parseInt(ss));
                    }

                    boolean updateResult = nodeService.updateById(node);
                    
                    if (updateResult) {
                        log.info("节点 {} 连接建立成功，状态更新为在线，版本: {}", nodeId, version);
                        
                        // 广播节点上线状态给所有管理员
                        JSONObject res = new JSONObject();
                        res.put("id", id);
                        res.put("type", "status");
                        res.put("data", 1);
                        broadcastNodeMessage(nodeId, res.toJSONString());
                        notificationUtil.notifyDeviceStatus(node, true);

                        // 节点上线后异步重试该节点相关、之前因离线等原因失败的任务队列项（如转发同步），
                        // 放到独立线程池执行，避免阻塞当前的 WebSocket 连接建立流程
                        offlineCheckScheduler.execute(() -> {
                            try {
                                taskQueueService.retryByNodeId(nodeId);
                            } catch (Exception e) {
                                log.warn("节点 {} 上线后重试任务队列异常: {}", nodeId, e.getMessage(), e);
                            }
                        });
                    } else {
                        log.info("节点 {} 状态更新失败", nodeId);
                    }
                } else {
                    log.info("节点 {} 不存在，无法更新状态", nodeId);
                    // 移除无效的会话
                    nodeSessions.remove(nodeId);
                }
            }

        } catch (Exception e) {
            log.info("建立连接时发生异常: {}", e.getMessage(), e);
            // 异常情况下，确保清理会话
            try {
                String id = session.getAttributes().get("id").toString();
                String type = session.getAttributes().get("type").toString();
                if (Objects.equals(type, "1")) {
                    Long nodeId = Long.valueOf(id);
                    nodeSessions.remove(nodeId);
                    log.info("由于异常，移除节点 {} 的会话", nodeId);
                }
            } catch (Exception cleanupException) {
                log.info("清理异常会话时出错: {}", cleanupException.getMessage());
            }
        }
    }

    // 连接关闭后
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        try {
            String id = session.getAttributes().get("id").toString();
            String type = session.getAttributes().get("type").toString();
            String sessionId = session.getId();
            
            log.info("连接关闭，ID: {}, 类型: {}, 状态: {}", id, type, status);
            
            if (!Objects.equals(type, "1")) {
                // 管理员连接关闭
                boolean removed = activeSessions.remove(session);
                log.info("管理员连接关闭，sessionId: {}, 移除结果: {}", sessionId, removed);
            } else {
                // 客户端节点连接关闭
                Long nodeId = Long.valueOf(id);
                
                // 验证当前会话是否还是活跃会话（关键：这里会自动过滤掉被覆盖的旧连接）
                WebSocketSession currentSession = nodeSessions.get(nodeId);
                if (currentSession == null || !currentSession.equals(session)) {
                    log.info("节点 {} 连接关闭，但已有新连接或会话不匹配，跳过状态更新", nodeId);
                    sessionLocks.remove(sessionId);
                    return;
                }
                
                log.info("节点 {} 当前活跃连接关闭，开始验证并更新状态", nodeId);

                    handleNodeSessionGone(nodeId);
            }
            
            // 清理session锁对象
            sessionLocks.remove(sessionId);

        } catch (Exception e) {
            log.info("关闭连接时发生异常: {}", e.getMessage(), e);
        }
    }

    /**
     * 节点会话已经失效（连接关闭，或长时间没有上报被判定为死连接）后的统一处理：
     * 立即清理连接映射，再按宽限期设置决定立刻标记离线还是延迟标记
     */
    private void handleNodeSessionGone(Long nodeId) {
        // 连接映射立即清理，保证消息路由的正确性不受宽限期影响
        nodeSessions.remove(nodeId);
        nodeLastSeen.remove(nodeId);

        long graceSeconds = resolveOfflineGraceSeconds(nodeId);
        if (graceSeconds <= 0) {
            markNodeOffline(nodeId);
        } else {
            log.info("节点 {} 断线，{} 秒宽限期后若仍未重连才标记离线", nodeId, graceSeconds);
            offlineCheckScheduler.schedule(() -> {
                if (!nodeSessions.containsKey(nodeId)) {
                    markNodeOffline(nodeId);
                } else {
                    log.info("节点 {} 已在宽限期内重连，跳过离线标记", nodeId);
                }
            }, graceSeconds, TimeUnit.SECONDS);
        }
    }

    /**
     * 节点心跳检测：节点每 2~3 秒会上报一次系统信息，如果超过 {@link #NODE_HEARTBEAT_TIMEOUT_MILLIS}
     * 没收到任何消息，说明设备大概率已断电或断网。这种情况下 TCP 连接是"半开"的，服务端收不到 close 事件，
     * 靠操作系统的 TCP 超时可能要几十分钟甚至更久才发现，期间节点状态一直显示在线。
     * 这里主动判定为断线：先按正常断线流程清理并标记离线，再尝试关闭底层连接
     * （不依赖关闭回调，因为对端已死时回调可能迟迟不来；之后即使回调触发，也会因为会话已不是当前会话而跳过）。
     */
    @Scheduled(fixedRate = 5000)
    public void checkNodeHeartbeat() {
        long now = System.currentTimeMillis();
        for (java.util.Map.Entry<Long, WebSocketSession> entry : nodeSessions.entrySet()) {
            Long nodeId = entry.getKey();
            WebSocketSession session = entry.getValue();
            Long lastSeen = nodeLastSeen.get(nodeId);
            if (lastSeen == null) {
                // 兜底：没有记录时从现在开始计时，避免误判
                nodeLastSeen.putIfAbsent(nodeId, now);
                continue;
            }
            if (now - lastSeen <= NODE_HEARTBEAT_TIMEOUT_MILLIS) {
                continue;
            }
            // 用 remove(key, value) 保证只处理仍是当前会话的节点，避免和刚好完成的重连冲突
            if (!nodeSessions.remove(nodeId, session)) {
                continue;
            }
            log.info("节点 {} 已 {} 秒没有上报数据，判定连接已失效", nodeId, (now - lastSeen) / 1000);
            sessionLocks.remove(session.getId());
            handleNodeSessionGone(nodeId);
            offlineCheckScheduler.execute(() -> {
                try {
                    session.close();
                } catch (Exception e) {
                    log.info("关闭节点 {} 的失效连接失败: {}", nodeId, e.getMessage());
                }
            });
        }
    }

    // 将节点标记为离线：更新状态、广播给管理端、发送离线通知
    private void markNodeOffline(Long nodeId) {
        try {
            Node node = nodeService.getById(nodeId);
            if (node == null) {
                log.info("节点 {} 不存在，无法更新离线状态", nodeId);
                return;
            }
            long offlineTime = System.currentTimeMillis();
            node.setStatus(0);
            node.setOfflineTime(offlineTime);
            String lastInfo = lastNodeInfo.remove(nodeId);
            if (lastInfo != null) {
                node.setLastInfo(lastInfo);
            }
            boolean updateResult = nodeService.updateById(node);
            if (updateResult) {
                log.info("节点 {} 状态更新为离线成功", nodeId);
                JSONObject res = new JSONObject();
                res.put("id", nodeId.toString());
                res.put("type", "status");
                res.put("data", 0);
                // 设备离线保留期：告诉节点状态页最后状态保留到什么时候；没启用时不带，页面沿用原来的行为
                long retainSeconds = offlineRetainPolicy.retainSeconds(nodeId);
                if (retainSeconds >= 0) {
                    res.put("retainedUntil", offlineTime + retainSeconds * 1000L);
                }
                broadcastNodeMessage(nodeId, res.toJSONString());
                notificationUtil.notifyDeviceStatus(node, false);
            } else {
                log.info("节点 {} 状态更新为离线失败", nodeId);
            }
        } catch (Exception e) {
            log.info("标记节点 {} 离线时发生异常: {}", nodeId, e.getMessage(), e);
        }
    }

    /**
     * 解析该节点断线后应等待多久才标记离线（秒）：优先取绑定该节点的设备组自定义设置，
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
                    cleanupSession(socketSession);
                }
            }
        } else {
            cleanupSession(socketSession);
        }
    }
    
    /**
     * 清理失效的session，自动识别是节点session还是管理员session
     */
    private static void cleanupSession(WebSocketSession session) {
        if (session == null) return;
        
        String sessionId = session.getId();
        
        // 清理session锁
        sessionLocks.remove(sessionId);
        
        boolean removedFromAdmin = activeSessions.remove(session);
        
        if (!removedFromAdmin) {
            nodeSessions.entrySet().removeIf(entry -> {
                if (entry.getValue() == session) {
                    return true;
                }
                return false;
            });
        }
    }

    /** 节点消息只发给能看到这个节点的连接：普通用户不该收到隐藏节点和别人的自建节点 */
    private void broadcastNodeMessage(Long nodeId, String message) {
        for (WebSocketSession session : activeSessions) {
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
                Object id = session.getAttributes().get("id");
                Object roleId = session.getAttributes().get("roleId");
                boolean demo = Boolean.TRUE.equals(session.getAttributes().get("demo"));
                User user = id == null ? null : userMapper.selectById(Integer.valueOf(id.toString()));
                if (!canKeepUserSession(user, roleId instanceof Integer ? (Integer) roleId : null, demo)) {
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

    /** 节点每 2~3 秒上报一次，每条都查库太重，按用户缓存一小段时间；权限变化最多延迟这么久生效 */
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

    public static GostDto send_msg(Long node_id, Object msg, String type) {
        return send_msg(node_id, msg, type, 10);
    }

    /**
     * @param timeoutSeconds 等待节点响应的最长时间；耗时较长的诊断命令（如 Traceroute）需要比默认 10 秒更长的窗口
     */
    public static GostDto send_msg(Long node_id, Object msg, String type, int timeoutSeconds) {
        WebSocketSession nodeSession = nodeSessions.get(node_id);

        if (nodeSession == null) {
            log.info("发送消息失败：节点 {} 不在线或会话不存在", node_id);
            GostDto result = new GostDto();
            result.setMsg("节点不在线");
            return result;
        }

        if (!nodeSession.isOpen()) {
            log.info("发送消息失败：节点 {} 连接已断开，清理会话", node_id);
            nodeSessions.remove(node_id);
            sessionLocks.remove(nodeSession.getId());
            GostDto result = new GostDto();
            result.setMsg("节点连接已断开");
            return result;
        }

        // 生成唯一的请求ID
        String requestId = UUID.randomUUID().toString();
        
        // 创建CompletableFuture用于等待响应
        CompletableFuture<GostDto> future = new CompletableFuture<>();
        pendingRequests.put(requestId, future);
        
        // 获取节点密钥用于加密
        String nodeSecret = (String) nodeSession.getAttributes().get("nodeSecret");

        try {
            JSONObject data = new JSONObject();
            data.put("type", type);
            data.put("data", msg);
            data.put("requestId", requestId);
            sendToUser(nodeSession, data.toJSONString(), nodeSecret);
            GostDto result = future.get(timeoutSeconds, TimeUnit.SECONDS);
            
            log.info("成功发送消息到节点 {} 并收到响应: {}", node_id, result.getMsg());
            return result;
            
        } catch (Exception e) {
            // 清理请求和映射关系
            pendingRequests.remove(requestId);

            GostDto result = new GostDto();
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
