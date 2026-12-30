package com.admin.common.utils;

import com.admin.common.dto.NodeSettingsSnapshot;
import com.admin.entity.DeviceGroup;
import com.admin.entity.Node;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.mapper.UserMapper;
import com.admin.service.DeviceGroupService;
import com.admin.service.NodeService;
import com.admin.service.ForwardService;
import com.admin.service.TaskQueueNodeService;
import com.admin.service.TaskQueueService;
import com.admin.service.ViteConfigService;
import com.admin.service.impl.TaskQueueServiceImpl;
import com.admin.service.impl.task.NodeSettingsSyncTaskHandler;
import com.admin.service.impl.NodeTrafficCycleServiceImpl;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketNodeLifecycleTest {

    private final WebSocketServer server = new WebSocketServer();

    @BeforeEach
    void setUp() {
        server.forwardService = mock(ForwardService.class);
        server.nodeService = mock(NodeService.class);
        server.notificationUtil = mock(NotificationUtil.class);
        server.deviceGroupService = mock(DeviceGroupService.class);
        server.offlineRetainPolicy = mock(OfflineRetainPolicy.class);
        server.viteConfigService = mock(ViteConfigService.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, 120L})
    void freshInstallReceivesPanelProtocolSettings(long revision) {
        long id = 49140L;
        Node node = node(id);
        node.setHttp(1);
        node.setSettingsRevision(revision);
        server.taskQueueService = mock(TaskQueueService.class);
        server.nodeSettingsSyncTaskHandler = mock(NodeSettingsSyncTaskHandler.class);
        when(server.nodeService.getById(id)).thenReturn(node);
        when(server.nodeService.update(any(), any())).thenAnswer(call -> {
            if (call.getArgument(0) == null) {
                UpdateWrapper<Node> update = call.getArgument(1);
                assertFalse(update.getSqlSet().contains("http"));
                assertTrue(update.getSqlSet().contains("settings_revision"));
                node.setSettingsRevision(1L);
            }
            return true;
        });
        WebSocketSession socket = session(id, Map.of("type", "1", "id", id, "nodeSecret", "test-fixture",
                "nodeVersion", "1.2.9", "nodeSettings", new NodeSettingsSnapshot(0, "", 0, 0, 0, 0)));
        try {
            server.afterConnectionEstablished(socket);
            verify(server.nodeSettingsSyncTaskHandler, timeout(3000)).queue(id);
            assertEquals(Math.max(1L, revision), node.getSettingsRevision());
        } finally {
            removeNodeSession(id);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void commandSeeingClosedSocketStillRecordsOfflineAndNotifies(boolean closeCallbackArrives) {
        long nodeId = 49105L;
        Node node = node(nodeId);
        when(server.nodeService.getById(nodeId)).thenReturn(node);
        when(server.nodeService.update(any(), any())).thenReturn(true);
        WebSocketSession socket = nodeSession(nodeId);
        registerNodeSession(nodeId, socket, System.currentTimeMillis());
        when(socket.isOpen()).thenReturn(false);
        sessionMap("sessionLocks").put(socket.getId(), new Object());

        try {
            assertEquals("节点连接已断开", WebSocketServer.send_msg(nodeId, new JSONObject(), "TcpPing", 1).getMsg());
            if (closeCallbackArrives) {
                server.afterConnectionClosed(socket, CloseStatus.NORMAL);
            }
            server.checkNodeHeartbeat();

            assertFalse(WebSocketServer.hasReportedOnlineNode(nodeId));
            assertFalse(sessionMap("sessionLocks").containsKey(socket.getId()));
            assertEquals(0, node.getStatus());
            verify(server.nodeService).update(any(), any());
            verify(server.notificationUtil).notifyDeviceStatus(node, false);
        } finally {
            removeNodeSession(nodeId);
            sessionMap("sessionLocks").remove(socket.getId());
        }
    }

    @Test
    void disablingGroupGraceRecalculatesTheDeadlineOfAnAlreadyDisconnectedNode() {
        long nodeId = 49106L;
        Node node = node(nodeId);
        when(server.nodeService.getById(nodeId)).thenReturn(node);
        when(server.nodeService.update(any(), any())).thenReturn(true);
        DeviceGroup group = new DeviceGroup();
        group.setOfflineGraceEnabled(1);
        group.setOfflineGraceSeconds(30);
        when(server.deviceGroupService.list(any())).thenReturn(List.of(group));
        WebSocketSession socket = nodeSession(nodeId);
        registerNodeSession(nodeId, socket, System.currentTimeMillis());

        try {
            server.afterConnectionClosed(socket, CloseStatus.NORMAL);
            assertTrue(WebSocketServer.hasReportedOnlineNode(nodeId));

            group.setOfflineGraceEnabled(0);
            WebSocketServer.offlineConfigChangedAfterCommit(true);
            server.checkNodeHeartbeat();

            assertFalse(WebSocketServer.hasReportedOnlineNode(nodeId));
            verify(server.notificationUtil).notifyDeviceStatus(node, false);
        } finally {
            removeNodeSession(nodeId);
        }
    }

    @Test
    void extendingGlobalGraceInvalidatesThePreviouslyScheduledDeadline() {
        long nodeId = 49107L;
        ViteConfig enabled = new ViteConfig();
        enabled.setValue("true");
        ViteConfig seconds = new ViteConfig();
        seconds.setValue("5");
        when(server.viteConfigService.getOne(any())).thenReturn(enabled, seconds);
        WebSocketSession socket = nodeSession(nodeId);
        registerNodeSession(nodeId, socket, System.currentTimeMillis());

        try {
            server.afterConnectionClosed(socket, CloseStatus.NORMAL);
            Object previous = sessionMap("pendingOffline").get(nodeId);

            seconds.setValue("30");
            when(server.viteConfigService.getOne(any())).thenReturn(enabled, seconds);
            WebSocketServer.offlineConfigChangedAfterCommit(true);
            server.checkNodeHeartbeat();
            ReflectionTestUtils.invokeMethod(server, "markNodeOffline", nodeId, previous);

            assertTrue(WebSocketServer.hasReportedOnlineNode(nodeId));
            verify(server.nodeService, never()).update(any(), any());
        } finally {
            removeNodeSession(nodeId);
        }
    }

    @Test
    void offlineDeadlineRunsWhileAnotherNodeIsRetryingTasks() throws Exception {
        long reconnectingId = 49101L;
        long disconnectingId = 49102L;
        Node disconnecting = node(disconnectingId);
        when(server.nodeService.getById(reconnectingId)).thenReturn(node(reconnectingId));
        when(server.nodeService.getById(disconnectingId)).thenReturn(disconnecting);
        when(server.nodeService.update(any(), any())).thenReturn(true);

        DeviceGroup grace = new DeviceGroup();
        grace.setOfflineGraceEnabled(1);
        grace.setOfflineGraceSeconds(3);
        when(server.deviceGroupService.list(any())).thenReturn(List.of(grace));

        var links = mock(TaskQueueNodeService.class);
        var tasks = new TaskQueueServiceImpl();
        ReflectionTestUtils.setField(tasks, "taskQueueNodeService", links);
        server.taskQueueService = tasks;
        CountDownLatch retryStarted = new CountDownLatch(1);
        CountDownLatch releaseRetry = new CountDownLatch(1);
        when(links.list(any())).thenAnswer(call -> {
            retryStarted.countDown();
            releaseRetry.await(10, TimeUnit.SECONDS);
            return List.of();
        });

        WebSocketSession reconnecting = nodeSession(reconnectingId);
        WebSocketSession closing = nodeSession(disconnectingId);
        try {
            server.afterConnectionEstablished(reconnecting);
            assertTrue(retryStarted.await(2, TimeUnit.SECONDS));
            server.afterConnectionEstablished(closing);
            server.afterConnectionClosed(closing, CloseStatus.NORMAL);

            verify(server.notificationUtil, timeout(5000)).notifyDeviceStatus(disconnecting, false);
        } finally {
            releaseRetry.countDown();
            ReflectionTestUtils.invokeMethod(tasks, "shutdownDispatchExecutor");
            removeNodeSession(reconnectingId);
            removeNodeSession(disconnectingId);
        }
    }

    @Test
    void onlineAndTelemetryEventsCarryTheNewlySavedNodeVersion() throws Exception {
        long nodeId = 49103L;
        long adminId = 49104L;
        Node node = node(nodeId);
        node.setVersion("1.2.7");
        when(server.nodeService.getById(nodeId)).thenReturn(node);
        when(server.nodeService.update(any(), any())).thenReturn(true);
        server.taskQueueService = mock(TaskQueueService.class);
        server.userMapper = mock(UserMapper.class);
        User admin = new User();
        admin.setRoleId(0);
        admin.setStatus(1);
        when(server.userMapper.selectById(adminId)).thenReturn(admin);
        WebSocketSession probe = session(adminId, Map.of("type", "0", "id", adminId, "roleId", 0));
        WebSocketSession connected = session(nodeId, Map.of("type", "1", "id", nodeId, "nodeSecret", "test-fixture",
                "nodeVersion", "1.2.9", "sourceIp", "203.0.113.10"));

        try {
            server.afterConnectionEstablished(probe);
            when(server.forwardService.queueOnlineNodeForwards(nodeId)).thenReturn(java.util.Set.of(77L));
            server.afterConnectionEstablished(connected);
            assertEquals("203.0.113.10", node.getDetectedIp());
            var order = org.mockito.Mockito.inOrder(server.forwardService, server.taskQueueService);
            order.verify(server.forwardService, timeout(2000)).queueOnlineNodeForwards(nodeId);
            order.verify(server.taskQueueService, timeout(2000)).retryByNodeId(nodeId, java.util.Set.of(77L));
            server.handleTextMessage(connected, new TextMessage("{\"memory_usage\":10}"));

            var saved = ArgumentCaptor.forClass(Node.class);
            verify(server.nodeService).update(saved.capture(), any(UpdateWrapper.class));
            assertEquals("1.2.9", saved.getValue().getVersion());
            var message = ArgumentCaptor.forClass(TextMessage.class);
            verify(probe, times(2)).sendMessage(message.capture());
            JSONObject event = JSONObject.parseObject(message.getAllValues().get(0).getPayload());
            assertEquals("status", event.getString("type"));
            assertEquals(1, event.getIntValue("data"));
            assertEquals(saved.getValue().getVersion(), event.getString("version"));
            JSONObject info = JSONObject.parseObject(message.getAllValues().get(1).getPayload());
            assertEquals("info", info.getString("type"));
            assertEquals(saved.getValue().getVersion(), info.getString("version"));
        } finally {
            server.afterConnectionClosed(probe, CloseStatus.NORMAL);
            removeNodeSession(nodeId);
        }
    }

    @Test
    void batchProbeCombinesVisibleNodesAndMasksDemoTelemetry() throws Exception {
        long userId = 49300L;
        long first = 49301L, second = 49302L, hidden = 49303L;
        var scheduler = mock(java.util.concurrent.ScheduledExecutorService.class);
        ReflectionTestUtils.setField(server, "probeSender", scheduler);
        server.userMapper = mock(UserMapper.class);
        User user = new User();
        user.setRoleId(1);
        user.setStatus(1);
        user.setDemoMode(1);
        when(server.userMapper.selectById(userId)).thenReturn(user);
        when(server.nodeService.getVisibleNodeIds((int) userId)).thenReturn(java.util.Set.of(first, second));
        WebSocketSession probe = session(userId, Map.of("type", "0", "id", userId, "roleId", 1,
                "demo", true, "probeBatch", true));

        try {
            server.afterConnectionEstablished(probe);
            for (long id : List.of(first, second, hidden)) {
                WebSocketSession source = nodeSession(id);
                registerNodeSession(id, source, System.currentTimeMillis());
                server.handleTextMessage(source, new TextMessage("{\"memory_usage\":10,\"ip\":\"192.0.2.1\"}"));
            }
            var task = ArgumentCaptor.forClass(Runnable.class);
            verify(scheduler).schedule(task.capture(), org.mockito.ArgumentMatchers.eq(100L),
                    org.mockito.ArgumentMatchers.eq(TimeUnit.MILLISECONDS));
            task.getValue().run();
            var frame = ArgumentCaptor.forClass(TextMessage.class);
            verify(probe).sendMessage(frame.capture());
            var event = JSONObject.parseObject(frame.getValue().getPayload());
            assertEquals("infoBatch", event.getString("type"));
            var samples = event.getJSONArray("data");
            assertEquals(2, samples.size());
            assertEquals(first, samples.getJSONObject(0).getLongValue("id"));
            assertEquals(second, samples.getJSONObject(1).getLongValue("id"));
            assertEquals("1.2.9", samples.getJSONObject(0).getString("version"));
            assertFalse(samples.getJSONObject(0).getJSONObject("data").containsKey("ip"));

            var source = (WebSocketSession) sessionMap("nodeSessions").get(first);
            server.handleTextMessage(source, new TextMessage("{\"memory_usage\":20}"));
            ReflectionTestUtils.invokeMethod(server, "broadcastNodeMessage", first,
                    "{\"type\":\"status\",\"id\":\"49301\",\"data\":0}");
            verify(scheduler, times(2)).schedule(task.capture(), org.mockito.ArgumentMatchers.eq(100L),
                    org.mockito.ArgumentMatchers.eq(TimeUnit.MILLISECONDS));
            task.getValue().run();
            verify(probe, times(3)).sendMessage(frame.capture());
            var sent = frame.getAllValues();
            assertEquals("infoBatch", JSONObject.parseObject(sent.get(sent.size() - 2).getPayload()).getString("type"));
            assertEquals("status", JSONObject.parseObject(sent.get(sent.size() - 1).getPayload()).getString("type"));
        } finally {
            server.afterConnectionClosed(probe, CloseStatus.NORMAL);
            for (long id : List.of(first, second, hidden)) removeNodeSession(id);
        }
    }

    @Test
    void probeReceivesTrafficInTheCorrectDirectionAndMissingSamplesKeepTheBaseline() throws Exception {
        long nodeId = 49110L;
        long adminId = 49111L;
        NodeTrafficCycleServiceImpl cycles = spy(new NodeTrafficCycleServiceImpl());
        ReflectionTestUtils.setField(cycles, "viteConfigService", server.viteConfigService);
        doReturn(null).when(cycles).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        server.nodeTrafficCycleService = cycles;
        server.userMapper = mock(UserMapper.class);
        User admin = new User();
        admin.setRoleId(0);
        admin.setStatus(1);
        when(server.userMapper.selectById(adminId)).thenReturn(admin);
        WebSocketSession probe = session(adminId, Map.of("type", "0", "id", adminId, "roleId", 0));
        WebSocketSession connected = nodeSession(nodeId);
        registerNodeSession(nodeId, connected, System.currentTimeMillis());

        try {
            server.afterConnectionEstablished(probe);
            server.handleTextMessage(connected, new TextMessage("""
                    {"memory_usage":10,"bytes_transmitted":1024,"bytes_received":4096,"boot_time":1700000000}
                    """));
            server.handleTextMessage(connected, new TextMessage("""
                    {"memory_usage":10,"boot_time":1700000000}
                    """));
            server.handleTextMessage(connected, new TextMessage("""
                    {"memory_usage":10,"bytes_transmitted":3072,"bytes_received":12288,"boot_time":1700000000}
                    """));

            var messages = ArgumentCaptor.forClass(TextMessage.class);
            verify(probe, times(3)).sendMessage(messages.capture());
            JSONObject unavailable = JSONObject.parseObject(messages.getAllValues().get(1).getPayload()).getJSONObject("data");
            assertFalse(unavailable.containsKey("cycle_upload"));
            assertFalse(unavailable.containsKey("cycle_download"));
            JSONObject latest = JSONObject.parseObject(messages.getAllValues().get(2).getPayload()).getJSONObject("data");
            assertEquals(3072L, latest.getLongValue("bytes_transmitted"));
            assertEquals(12288L, latest.getLongValue("bytes_received"));
            assertEquals(2048L, latest.getLongValue("cycle_upload"));
            assertEquals(8192L, latest.getLongValue("cycle_download"));
        } finally {
            server.afterConnectionClosed(probe, CloseStatus.NORMAL);
            removeNodeSession(nodeId);
        }
    }

    private static Node node(long id) {
        Node node = new Node();
        node.setId(id);
        node.setStatus(1);
        node.setSecret("test-fixture");
        return node;
    }

    private static WebSocketSession nodeSession(long id) {
        return session(id, Map.of("type", "1", "id", id, "nodeSecret", "test-fixture", "nodeVersion", "1.2.9"));
    }

    private static WebSocketSession session(long id, Map<String, Object> attributes) {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("lifecycle-" + id);
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(attributes);
        return session;
    }

    private static void removeNodeSession(long nodeId) {
        for (String field : List.of("nodeSessions", "nodeLastSeen", "pendingOffline", "lastNodeInfo")) {
            sessionMap(field).remove(nodeId);
        }
    }

    private static void registerNodeSession(long nodeId, WebSocketSession socket, long lastSeen) {
        sessionMap("nodeSessions").put(nodeId, socket);
        sessionMap("nodeLastSeen").put(nodeId, lastSeen);
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> sessionMap(String field) {
        return (Map<Object, Object>) ReflectionTestUtils.getField(WebSocketServer.class, field);
    }

    @Test
    void onlyCurrentSessionCanReportOrClearPublicIps() {
        long id = 98532L;
        WebSocketSession current = nodeSession(id);
        registerNodeSession(id, current, System.currentTimeMillis());
        try {
            TextMessage report = new TextMessage("""
                    {"type":"public_ips","ipv4":"1.1.1.1","ipv6":"2606:4700:4700::1111"}
                    """);
            server.handleTextMessage(nodeSession(id), report);
            verify(server.nodeService, never()).recordPublicIps(any(), any(), any(), any());
            server.handleTextMessage(current, report);
            var guard = ArgumentCaptor.forClass(java.util.function.BooleanSupplier.class);
            verify(server.nodeService).recordPublicIps(eq(id), eq("test-fixture"),
                    eq("1.1.1.1,2606:4700:4700::1111"), guard.capture());
            assertTrue(guard.getValue().getAsBoolean());
            server.handleTextMessage(current, new TextMessage("""
                    {"type":"public_ips","ipv4":"","ipv6":""}
                    """));
            verify(server.nodeService).recordPublicIps(eq(id), eq("test-fixture"), isNull(), any());
            registerNodeSession(id, nodeSession(id), System.currentTimeMillis());
            assertFalse(guard.getValue().getAsBoolean());
        } finally {
            removeNodeSession(id);
        }
    }
}
