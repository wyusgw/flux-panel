package com.admin.service.impl;

import com.admin.common.dto.ChainExitHop;
import com.admin.common.lang.R;
import com.admin.common.utils.ChainExit;
import com.admin.common.utils.TunnelResolver;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.DeviceGroup;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.PackagePlan;
import com.admin.entity.TaskQueue;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.mapper.ForwardMapper;
import com.admin.mapper.TaskQueueMapper;
import com.admin.mapper.TaskQueueNodeMapper;
import com.admin.service.DemoChangeService;
import com.admin.service.DeviceGroupService;
import com.admin.service.FlowBillingHistory;
import com.admin.service.NodeService;
import com.admin.service.PackagePlanService;
import com.admin.service.TaskQueueService;
import com.admin.service.TunnelService;
import com.admin.service.UserService;
import com.admin.service.impl.task.ForwardSyncTaskHandler;
import com.admin.service.impl.task.NodeSettingsSyncTaskHandler;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class IngressPolicySyncTest {

    private static final long GROUP_ID = 91L;
    private static final long ENTRY_ID = 9101L;
    private static final long EXIT_ID = 9102L;
    private static final long NEW_EXIT_ID = 9103L;

    private final ForwardServiceImpl forwards = spy(new ForwardServiceImpl());
    private final TunnelResolver resolver = mock(TunnelResolver.class);
    private final TaskQueueService tasks = mock(TaskQueueService.class);
    private final DeviceGroup group = new DeviceGroup();
    private final Forward rule = new Forward();
    private final List<JSONObject> commands = new ArrayList<>();
    private EmbeddedDatabase database;
    private Forward saved;
    private Map<Long, WebSocketSession> sessions;
    private Function<JSONObject, String> nodeReply = command -> "OK";

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName(UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE").build();
        ReflectionTestUtils.setField(forwards, "transactionTemplate", new TransactionTemplate(new DataSourceTransactionManager(database)));
        group.setId(GROUP_ID);
        group.setDirectForwardMode(2);
        rule.setId(77L);
        rule.setUserId(5);
        rule.setInDeviceGroupId(GROUP_ID);
        rule.setOutDeviceGroupId(92L);
        rule.setInPort(15000);
        rule.setOutPort(15001);
        rule.setRemoteAddr("192.0.2.20:443");
        rule.setStatus(1);

        var groups = mock(DeviceGroupService.class);
        when(groups.getById(GROUP_ID)).thenReturn(group);
        when(groups.getOne(any())).thenReturn(group);
        ReflectionTestUtils.setField(forwards, "deviceGroupService", groups);
        ReflectionTestUtils.setField(forwards, "tunnelResolver", resolver);
        ReflectionTestUtils.setField(forwards, "taskQueueService", tasks);
        when(tasks.enqueue(eq("FORWARD_SYNC"), anyString(), anyString(), anyList(), isNull())).thenReturn(8L);
        doReturn(List.of(rule)).when(forwards).list(any());
        doReturn(rule).when(forwards).getOne(any());

        var users = mock(UserService.class);
        var owner = new User();
        owner.setRoleId(0);
        owner.setStatus(1);
        owner.setFlow(User.UNLIMITED_TRAFFIC_GB);
        when(users.getById(5)).thenReturn(owner);
        when(users.getOne(any())).thenReturn(owner);
        ReflectionTestUtils.setField(forwards, "userService", users);
        var nodes = mock(NodeService.class);
        var entry = new Node();
        entry.setId(ENTRY_ID);
        entry.setVersion("1.2.9");
        entry.setPortSta(15000);
        entry.setPortEnd(15100);
        when(nodes.getNodeById(ENTRY_ID)).thenReturn(entry);
        var exit = new Node();
        exit.setId(EXIT_ID);
        exit.setPortSta(15000);
        exit.setPortEnd(15100);
        when(nodes.getNodeById(EXIT_ID)).thenReturn(exit);
        ReflectionTestUtils.setField(forwards, "nodeService", nodes);

        var tunneled = new Tunnel();
        tunneled.setType(2);
        tunneled.setStatus(1);
        tunneled.setInNodeId(ENTRY_ID);
        tunneled.setOutNodeId(EXIT_ID);
        when(resolver.resolveTunnel(rule)).thenReturn(tunneled);
        var direct = new Tunnel();
        direct.setType(1);
        direct.setStatus(1);
        direct.setInNodeId(ENTRY_ID);
        when(resolver.resolveTunnel(null, GROUP_ID, null)).thenReturn(direct);

        sessions = (Map<Long, WebSocketSession>) ReflectionTestUtils.getField(WebSocketServer.class, "nodeSessions");
        sessions.put(ENTRY_ID, nodeSession(ENTRY_ID));
        sessions.put(EXIT_ID, nodeSession(EXIT_ID));
    }

    private WebSocketSession nodeSession(long nodeId) throws Exception {
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("ingress-policy-" + nodeId);
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(Map.of());
        doAnswer(call -> {
            TextMessage message = call.getArgument(0);
            JSONObject command = JSONObject.parseObject(message.getPayload());
            command.put("nodeId", nodeId);
            commands.add(command);
            JSONObject reply = new JSONObject();
            reply.put("message", nodeReply.apply(command));
            ReflectionTestUtils.invokeMethod(new WebSocketServer(), "completeNodeCommand", command.getString("requestId"), reply);
            return null;
        }).when(session).sendMessage(any());
        return session;
    }

    @AfterEach
    @SuppressWarnings("unchecked")
    void tearDown() {
        database.shutdown();
        if (sessions != null) {
            sessions.remove(ENTRY_ID);
            sessions.remove(EXIT_ID);
            sessions.remove(NEW_EXIT_ID);
        }
        var locks = (Map<String, Object>) ReflectionTestUtils.getField(WebSocketServer.class, "sessionLocks");
        locks.remove("ingress-policy-" + ENTRY_ID);
        locks.remove("ingress-policy-" + EXIT_ID);
        locks.remove("ingress-policy-" + NEW_EXIT_ID);
    }

    @Test
    void reconnectAuditScanAndNodeRetryDeliverPendingConfigurationOnce() throws Exception {
        checkReconnectAttempts(false, true);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reconnectAuditFailureConsumesOnlyOneAttemptAndCanRetryLater(boolean alreadyQueued) throws Exception {
        checkReconnectAttempts(true, alreadyQueued);
    }

    private TaskQueueServiceImpl reconnectQueue(JdbcTemplate jdbc, NodeSettingsSyncTaskHandler settings, boolean rejectUpdate)
            throws Exception {
        jdbc.execute("CREATE TABLE task_queue (id BIGINT AUTO_INCREMENT PRIMARY KEY, task_type VARCHAR(50), "
                + "dedup_key VARCHAR(100), payload TEXT, status VARCHAR(20), retry_count INT, last_error TEXT, "
                + "created_time BIGINT, updated_time BIGINT, completed_time BIGINT)");
        jdbc.execute("CREATE TABLE task_queue_node (id BIGINT AUTO_INCREMENT PRIMARY KEY, task_queue_id BIGINT, node_id BIGINT)");
        var config = new MybatisConfiguration();
        config.addMapper(TaskQueueMapper.class);
        config.addMapper(TaskQueueNodeMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(config);
        var sql = new SqlSessionTemplate(factory.getObject());
        var queue = new TaskQueueServiceImpl();
        var links = new TaskQueueNodeServiceImpl();
        ReflectionTestUtils.setField(queue, "baseMapper", sql.getMapper(TaskQueueMapper.class));
        ReflectionTestUtils.setField(links, "baseMapper", sql.getMapper(TaskQueueNodeMapper.class));
        ReflectionTestUtils.setField(queue, "taskQueueNodeService", links);
        var handler = new ForwardSyncTaskHandler();
        ReflectionTestUtils.setField(handler, "forwardService", forwards);
        when(settings.handle(any())).thenReturn(R.ok());
        ReflectionTestUtils.setField(queue, "handlerMap", Map.of("FORWARD_SYNC", handler,
                NodeSettingsSyncTaskHandler.TASK_TYPE, settings));
        ReflectionTestUtils.setField(forwards, "taskQueueService", queue);
        rule.setTunnelId(9);
        rule.setInDeviceGroupId(null);
        rule.setOutDeviceGroupId(null);
        Tunnel direct = resolver.resolveTunnel(null, GROUP_ID, null);
        when(resolver.resolveTunnel(rule)).thenReturn(direct);
        doReturn(rule).when(forwards).getById(rule.getId());
        if (rejectUpdate) {
            nodeReply = command -> "UpdateService".equals(command.getString("type")) ? "listener unavailable" : "OK";
            doReturn(true).when(forwards).updateById(any(Forward.class));
        }
        return queue;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reconnectAuditOverlappingScheduledDispatch(boolean rejectUpdate) throws Exception {
        var jdbc = new JdbcTemplate(database);
        var queue = reconnectQueue(jdbc, mock(NodeSettingsSyncTaskHandler.class), rejectUpdate);
        jdbc.execute("ALTER TABLE task_queue ADD next_run_at BIGINT GENERATED ALWAYS AS "
                + "(updated_time + CASE retry_count WHEN 0 THEN 0 WHEN 1 THEN 300000 ELSE 600000 END)");
        // Keep both production workers queued until the scheduler and the reconnect scan have selected the same revision.
        var workers = new java.util.concurrent.LinkedBlockingQueue<Runnable>();
        var pool = mock(java.util.concurrent.ExecutorService.class);
        doAnswer(call -> {
            workers.add(call.getArgument(0, Runnable.class));
            return null;
        }).when(pool).submit(any(Runnable.class));
        ReflectionTestUtils.setField(queue, "dispatchExecutor", pool);
        try {
            long id = queue.enqueue("FORWARD_SYNC", "77", "{\"forwardId\":77}", List.of(ENTRY_ID), null);
            queue.wakePendingTasks();
            Runnable scheduled = workers.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(scheduled);
            assertEquals(Set.of(id), forwards.queueOnlineNodeForwards(ENTRY_ID));
            Runnable reconnect = workers.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            assertNotNull(reconnect);
            scheduled.run();
            assertEquals(1, commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type"))).count());
            if (rejectUpdate) {
                assertTrue(jdbc.queryForObject("SELECT next_run_at FROM task_queue WHERE id=?", Long.class, id)
                        > System.currentTimeMillis());
            }
            reconnect.run();
            assertEquals(rejectUpdate ? 2 : 1,
                    commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type"))).count());
            assertEquals(rejectUpdate ? 2 : 0, queue.getById(id).getRetryCount());
        } finally {
            ReflectionTestUtils.invokeMethod(queue, "shutdownDispatchExecutor");
        }
    }

    private void checkReconnectAttempts(boolean rejectUpdate, boolean alreadyQueued) throws Exception {
        var jdbc = new JdbcTemplate(database);
        var settings = mock(NodeSettingsSyncTaskHandler.class);
        var queue = reconnectQueue(jdbc, settings, rejectUpdate);
        try {
            Long related = queue.enqueue(NodeSettingsSyncTaskHandler.TASK_TYPE, "entry-settings", "{}", List.of(ENTRY_ID), null);
            Long unrelated = queue.enqueue(NodeSettingsSyncTaskHandler.TASK_TYPE, "exit-settings", "{}", List.of(EXIT_ID), null);
            Long existing = alreadyQueued
                    ? queue.enqueue("FORWARD_SYNC", "77", "{\"forwardId\":77}", List.of(ENTRY_ID), null)
                    : null;
            Set<Long> dispatched = forwards.queueOnlineNodeForwards(ENTRY_ID);
            assertEquals(1, dispatched.size());
            Long first = dispatched.iterator().next();
            if (alreadyQueued) assertEquals(existing, first);
            if (rejectUpdate) {
                // Allow the configuration worker to finish before the reconnect retry worker reads the queue.
                long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                while (queue.getById(first).getRetryCount() == 0 || queue.executingTaskIds().contains(first)) {
                    assertTrue(System.nanoTime() < deadline, "first dispatch did not finish");
                    Thread.sleep(10);
                }
            }
            queue.retryByNodeId(ENTRY_ID, dispatched);
            var executor = (java.util.concurrent.ExecutorService) ReflectionTestUtils.getField(queue, "nodeRetryExecutor");
            executor.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
            if (rejectUpdate) {
                TaskQueue pending = queue.getById(first);
                assertEquals("PENDING", pending.getStatus());
                assertEquals(1, pending.getRetryCount());
                assertTrue(pending.getLastError().contains("listener unavailable"));
            } else {
                waitForSuccessfulSync(jdbc, first);
                assertEquals("SUCCESS", queue.getById(first).getStatus());
            }
            assertEquals(1, commands.stream()
                    .filter(cmd -> "UpdateService".equals(cmd.getString("type"))).count());

            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM task_queue WHERE task_type='FORWARD_SYNC'", Integer.class));
            assertEquals("SUCCESS", queue.getById(related).getStatus());
            assertEquals("PENDING", queue.getById(unrelated).getStatus());
            verify(settings, times(1)).handle(any());
            if (rejectUpdate) {
                nodeReply = command -> "OK";
                doReturn(true).when(forwards).update(isNull(), any());
                Set<Long> nextDispatch = forwards.queueOnlineNodeForwards(ENTRY_ID);
                assertEquals(Set.of(first), nextDispatch);
                queue.retryByNodeId(ENTRY_ID, nextDispatch);
                executor.submit(() -> {}).get(5, java.util.concurrent.TimeUnit.SECONDS);
                waitForSuccessfulSync(jdbc, first);
                assertEquals("SUCCESS", queue.getById(first).getStatus());
                verify(settings, times(1)).handle(any());
                assertEquals(2, commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type"))).count());
            }
        } finally {
            ReflectionTestUtils.invokeMethod(queue, "shutdownDispatchExecutor");
        }
    }

    private void waitForSuccessfulSync(JdbcTemplate jdbc, long taskId) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (jdbc.queryForObject("SELECT COUNT(*) FROM task_queue WHERE id = ? AND status='SUCCESS'",
                Integer.class, taskId) == 0) {
            assertTrue(System.nanoTime() < deadline, "sync task did not complete");
            Thread.sleep(10);
        }
    }

    @Test
    void reconnectAuditErrorRuleIsQueuedWithoutExistingTask() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE forward (id BIGINT PRIMARY KEY, status INT, updated_time BIGINT)");
        jdbc.update("INSERT INTO forward (id, status) VALUES (77, -1)");
        var config = new MybatisConfiguration();
        config.addMapper(ForwardMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(config);
        factory.setDataSource(database);
        ReflectionTestUtils.setField(forwards, "baseMapper", new SqlSessionTemplate(factory.getObject()).getMapper(ForwardMapper.class));
        doCallRealMethod().when(forwards).list(any());
        doReturn(rule).when(forwards).getById(77L);
        rule.setStatus(-1);
        rule.setOutDeviceGroupId(null);
        group.setDirectForwardMode(1);
        Tunnel direct = resolver.resolveTunnel(null, GROUP_ID, null);
        when(resolver.resolveTunnel(rule)).thenReturn(direct);

        forwards.queueOnlineNodeForwards(ENTRY_ID);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("77"), payload.capture(), eq(List.of(ENTRY_ID)), isNull());
        verify(tasks).dispatch(8L);
        R result = handleTask(payload.getValue());
        assertEquals(0, result.getCode(), result.getMsg());
        assertTrue(sent("UpdateService", ENTRY_ID));
        assertEquals(1, jdbc.queryForObject("SELECT status FROM forward WHERE id=77", Integer.class));
    }

    @Test
    void reconnectScanSkipsDeletedAndPausedRulesAndReusesPendingWork() {
        doReturn(null, rule, rule).when(forwards).getById(rule.getId());
        forwards.queueOnlineNodeForwards(ENTRY_ID);
        rule.setStatus(0);
        forwards.queueOnlineNodeForwards(ENTRY_ID);
        verifyNoInteractions(tasks);

        rule.setStatus(1);
        TaskQueue existing = new TaskQueue();
        existing.setId(18L);
        when(tasks.getOne(any())).thenReturn(existing);
        forwards.queueOnlineNodeForwards(ENTRY_ID);
        verify(tasks).dispatch(18L);
        verify(tasks, never()).enqueue(any(), any(), any(), any(), any());
    }

    @Test
    void portForwardOnReinstalledEntryNeedsNoExitSession() {
        rule.setTunnelId(9);
        rule.setInDeviceGroupId(null);
        rule.setOutDeviceGroupId(null);
        Tunnel direct = resolver.resolveTunnel(null, GROUP_ID, null);
        when(resolver.resolveTunnel(rule)).thenReturn(direct);
        doReturn(rule).when(forwards).getById(rule.getId());
        sessions.remove(EXIT_ID);
        nodeReply = command -> "UpdateService".equals(command.getString("type")) ? "not found" : "OK";

        forwards.queueOnlineNodeForwards(ENTRY_ID);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("77"), payload.capture(), eq(List.of(ENTRY_ID)), isNull());
        R result = handleTask(payload.getValue());
        assertEquals(0, result.getCode(), result.getMsg());
        assertTrue(sent("AddService", ENTRY_ID));
        assertTrue(commands.stream().allMatch(command -> command.getLongValue("nodeId") == ENTRY_ID));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void reconnectScanIncludesRecordedBackupAndIntermediateHop(boolean chained) {
        doReturn(rule).when(forwards).getById(rule.getId());
        Tunnel tunnel = resolver.resolveTunnel(rule);
        if (chained) {
            tunnel.setChainHops(List.of(new ChainExitHop(NEW_EXIT_ID, 93L, 15002, "tls", "192.0.2.3"),
                    new ChainExitHop(EXIT_ID, 92L, 15001, "tls", "192.0.2.2")));
        } else {
            tunnel.setBackupOutNodeIds(List.of(NEW_EXIT_ID));
        }
        forwards.queueOnlineNodeForwards(NEW_EXIT_ID);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("77"), anyString(),
                eq(List.of(ENTRY_ID, EXIT_ID, NEW_EXIT_ID)), isNull());
        verify(tasks).dispatch(8L);
    }

    @ParameterizedTest
    @ValueSource(longs = {ENTRY_ID, EXIT_ID})
    void onlineNodeQueuesRuleAndRebuildsMissingServices(long onlineId) {
        group.setDirectForwardMode(1);
        Tunnel tunnel = resolver.resolveTunnel(rule);
        tunnel.setProtocol("wss");
        tunnel.setOutIp("192.0.2.2");
        tunnel.setTcpListenAddr("");
        tunnel.setUdpListenAddr("");
        doReturn(rule).when(forwards).getById(rule.getId());
        nodeReply = command -> command.getLongValue("nodeId") == onlineId
                && command.getString("type").startsWith("Update") ? "not found" : "OK";

        forwards.queueOnlineNodeForwards(NEW_EXIT_ID);
        verify(tasks, never()).dispatch(anyLong());
        forwards.queueOnlineNodeForwards(onlineId);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("77"), payload.capture(), eq(List.of(ENTRY_ID, EXIT_ID)), isNull());
        verify(tasks).dispatch(8L);
        R result = handleTask(payload.getValue());
        assertEquals(0, result.getCode(), result.getMsg());
        assertTrue(sent("UpdateService", ENTRY_ID));
        assertTrue(sent("UpdateService", EXIT_ID));
        assertTrue(sent("AddService", onlineId));
        assertEquals(onlineId == ENTRY_ID, sent("AddChains", ENTRY_ID));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void forcedDirectClearsTheOldExitAndPreservesThePortAndPausedState(boolean running) {
        rule.setStatus(running ? 1 : 0);
        doAnswer(call -> {
            saved = call.getArgument(0);
            UpdateWrapper<?> patch = call.getArgument(1);
            assertTrue(patch.getSqlSet().contains("out_port="));
            return true;
        }).when(forwards).update(any(Forward.class), any());

        // Re-saving an existing forced policy reconciles rules created under the previous behavior.
        assertTrue(forwards.queueIngressPolicySync(GROUP_ID, ENTRY_ID, 2, false, null));
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("ingress-policy:" + GROUP_ID), payload.capture(),
                eq(List.of(ENTRY_ID, EXIT_ID)), isNull());
        verify(tasks).dispatch(8L);
        TaskQueue item = new TaskQueue();
        item.setPayload(payload.getValue());
        var handler = new ForwardSyncTaskHandler();
        ReflectionTestUtils.setField(handler, "forwardService", forwards);
        assertEquals(0, handler.handle(item).getCode());

        assertNotNull(saved);
        assertEquals(15000, saved.getInPort());
        assertNull(saved.getOutDeviceGroupId());
        assertNull(saved.getOutPort());
        assertEquals(running ? 1 : 0, saved.getStatus());
        assertTrue(sent("DeleteService", ENTRY_ID));
        assertFalse(sent("DeleteService", EXIT_ID));
        assertEquals(running, sent("AddService", ENTRY_ID));
        assertFalse(sent("AddService", EXIT_ID));
    }

    @Test
    void forbiddenDirectPausesTheExistingListener() {
        group.setDirectForwardMode(0);
        rule.setOutDeviceGroupId(null);
        Tunnel direct = resolver.resolveTunnel(null, GROUP_ID, null);
        when(resolver.resolveTunnel(rule)).thenReturn(direct);
        doReturn(true).when(forwards).update(isNull(), any());

        assertEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 0, null).getCode());

        assertTrue(sent("PauseService", ENTRY_ID));
        assertFalse(sent("AddService", ENTRY_ID));
        verify(forwards).update(isNull(), any());
    }

    @Test
    void anOfflineExitDoesNotBlockTheSwitchAndIsCleanedWhenItReconnects() throws Exception {
        sessions.remove(EXIT_ID);
        var jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE forward (id BIGINT PRIMARY KEY, user_id INT, tunnel_id INT, in_device_group_id BIGINT, "
                + "out_device_group_id BIGINT, in_port INT, out_port INT, remote_addr VARCHAR(100), status INT, "
                + "updated_time BIGINT, backup_out_node_ids VARCHAR(100), chain_hops VARCHAR(1000), exit_protocol VARCHAR(20), "
                + "device_config_synced BOOLEAN DEFAULT FALSE)");
        jdbc.update("INSERT INTO forward (id, out_device_group_id, in_port, out_port) VALUES (77, 92, 15000, 15001)");
        var mybatis = new MybatisConfiguration();
        mybatis.addMapper(ForwardMapper.class);
        mybatis.addMapper(TaskQueueMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(mybatis);
        var mappers = new SqlSessionTemplate(factory.getObject());
        ReflectionTestUtils.setField(forwards, "baseMapper", mappers.getMapper(ForwardMapper.class));
        doAnswer(call -> {
            saved = call.getArgument(0);
            return call.callRealMethod();
        }).when(forwards).update(any(Forward.class), any());

        assertEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 2, null).getCode());

        assertNotNull(saved);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM forward WHERE id = 77 "
                + "AND status = 1 AND in_port = 15000 AND out_device_group_id IS NULL AND out_port IS NULL", Integer.class));
        assertTrue(sent("AddService", ENTRY_ID));
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), startsWith("ingress-cleanup:77:"), payload.capture(),
                eq(List.of(ENTRY_ID, EXIT_ID)), isNull());
        TaskQueue cleanup = new TaskQueue();
        cleanup.setPayload(payload.getValue());
        var handler = new ForwardSyncTaskHandler();
        ReflectionTestUtils.setField(handler, "forwardService", forwards);
        doReturn(saved).when(forwards).getById(rule.getId());
        assertNotEquals(0, handler.handle(cleanup).getCode());
        assertTrue(sent("DeleteChains", ENTRY_ID));
        assertFalse(sent("DeleteService", EXIT_ID));

        jdbc.execute("CREATE TABLE task_queue (id BIGINT, task_type VARCHAR(50), dedup_key VARCHAR(100), "
                + "status VARCHAR(20), payload TEXT)");
        jdbc.execute("CREATE TABLE task_queue_node (task_queue_id BIGINT, node_id BIGINT)");
        jdbc.update("INSERT INTO task_queue VALUES (8, 'FORWARD_SYNC', 'ingress-cleanup:77:8', 'PENDING', ?)", payload.getValue());
        jdbc.update("INSERT INTO task_queue_node VALUES (8, ?)", EXIT_ID);
        var queueMapper = mappers.getMapper(TaskQueueMapper.class);
        when(tasks.pendingForwardPayloads(anyLong(), anyString())).thenAnswer(call ->
                queueMapper.pendingForwardPayloads(call.getArgument(0), call.getArgument(1)));
        ReflectionTestUtils.setField(forwards, "tunnelService", mock(TunnelService.class));
        var nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        Node exit = new Node();
        exit.setPortSta(15001);
        exit.setPortEnd(15002);
        when(nodes.getNodeById(EXIT_ID)).thenReturn(exit);
        assertEquals(15002, ReflectionTestUtils.<Integer>invokeMethod(forwards, "allocatePortForNode", EXIT_ID, null));

        sessions.put(EXIT_ID, nodeSession(EXIT_ID));
        assertEquals(0, handler.handle(cleanup).getCode());
        assertTrue(sent("DeleteService", EXIT_ID));
        jdbc.update("UPDATE task_queue SET status = 'SUCCESS' WHERE id = 8");
        assertEquals(15001, ReflectionTestUtils.<Integer>invokeMethod(forwards, "allocatePortForNode", EXIT_ID, null));
    }

    @Test
    void cleanupKeepsAnExitThatWasSelectedAgain() {
        Tunnel tunneled = resolver.resolveTunnel(rule);
        doReturn(rule).when(forwards).getById(rule.getId());

        assertEquals(0, forwards.cleanPreviousIngressPath(rule.getId(), tunneled, "77_5_0").getCode());

        assertTrue(commands.isEmpty());
    }

    @Test
    void anOfflineEntryLeavesTheForcedSwitchPending() {
        sessions.remove(ENTRY_ID);

        assertNotEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 2, null).getCode());

        assertTrue(commands.isEmpty());
        verify(forwards, never()).update(any(Forward.class), any());
    }

    @Test
    void olderQueuedPoliciesCannotReplaceTheLatestSelection() {
        group.setDirectForwardMode(1);

        assertEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 2, null).getCode());

        assertTrue(commands.isEmpty());
        verify(forwards, never()).list(any());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void dualRoleGroupsIgnoreStoredPoliciesAndPendingRetries(int legacyMode) {
        group.setDirection("both");
        group.setDirectForwardMode(legacyMode);

        assertNull(ForwardServiceImpl.directForwardError(group, null));
        assertNull(ForwardServiceImpl.directForwardError(group, new DeviceGroup()));
        assertEquals(0, forwards.retryIngressPolicySync(GROUP_ID, legacyMode, null).getCode());
        verify(forwards, never()).list(any());
        assertTrue(commands.isEmpty());
    }

    @Test
    void packageConnectionLimitsAttachToEntryAndAreRemovedWhenCleared() {
        UserService users = (UserService) ReflectionTestUtils.getField(forwards, "userService");
        users.getById(5).setPackageId(7L);
        var plans = mock(PackagePlanService.class);
        var plan = new PackagePlan();
        plan.setUserConnLimit(120);
        plan.setUserIpLimit(5);
        when(plans.getById(7L)).thenReturn(plan);
        ReflectionTestUtils.setField(forwards, "packagePlanService", plans);
        nodeReply = cmd -> "UpdateCLimiters".equals(cmd.getString("type")) ? "not found" : "OK";

        ReflectionTestUtils.invokeMethod(forwards, "refreshForwardLimits", rule);
        assertTrue(sent("AddCLimiters", ENTRY_ID));
        assertFalse(sent("AddCLimiters", EXIT_ID));
        var config = commands.stream().filter(cmd -> "AddCLimiters".equals(cmd.getString("type")))
                .findFirst().orElseThrow().getJSONObject("data");
        assertEquals("77", config.getString("name"));
        assertEquals(List.of("$ 120", "$$ 5"), config.getJSONArray("limits"));
        var listeners = commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type")))
                .findFirst().orElseThrow().getJSONArray("data");
        assertEquals("77", listeners.getJSONObject(0).getString("climiter"));
        assertEquals("77", listeners.getJSONObject(1).getString("climiter"));

        commands.clear();
        plan.setUserConnLimit(0);
        plan.setUserIpLimit(0);
        ReflectionTestUtils.invokeMethod(forwards, "refreshForwardLimits", rule);
        assertTrue(sent("DeleteCLimiters", ENTRY_ID));
        assertTrue(sent("UpdateService", ENTRY_ID));
        assertFalse(sent("AddCLimiters", ENTRY_ID));
    }

    @Test
    void savedUdpSettingsAreSentOnlyToTheExistingEntry() {
        group.setDirectForwardMode(1);
        Tunnel deployed = resolver.resolveTunnel(rule);
        deployed.setTcpListenAddr("");
        deployed.setUdpListenAddr("");
        deployed.setUdpSourceInOut(true);
        doReturn(rule).when(forwards).getById(rule.getId());

        forwards.queueDeviceGroupSync(GROUP_ID, true, Set.of(), null);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("device-group:" + GROUP_ID), payload.capture(),
                eq(List.of(ENTRY_ID, EXIT_ID)), isNull());
        assertEquals(0, handleTask(payload.getValue()).getCode());
        assertTrue(sent("UpdateService", ENTRY_ID));
        assertFalse(sent("UpdateService", EXIT_ID));
        JSONObject update = commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type"))).findFirst().orElseThrow();
        var services = update.getJSONArray("data");
        assertEquals(":15000", services.getJSONObject(0).getString("addr"));
        assertEquals(":15000", services.getJSONObject(1).getString("addr"));
        assertTrue(services.getJSONObject(1).getJSONObject("listener").getJSONObject("metadata").getBooleanValue("sourceInOut"));
    }

    @Test
    void udpSettingsWaitForTheEntryToSupportSourceBinding() {
        group.setDirectForwardMode(1);
        resolver.resolveTunnel(rule).setUdpSourceInOut(true);
        doReturn(rule).when(forwards).getById(rule.getId());
        NodeService nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        Node entry = nodes.getNodeById(ENTRY_ID);
        entry.setVersion("1.2.6");

        var unsupported = forwards.retryDeviceGroupSync(GROUP_ID, true, List.of(), null);
        assertNotEquals(0, unsupported.getCode());
        assertTrue(unsupported.getMsg().contains("1.2.7"));
        assertFalse(sent("UpdateService", ENTRY_ID));

        entry.setVersion("1.2.7");
        assertEquals(0, forwards.retryDeviceGroupSync(GROUP_ID, true, List.of(), null).getCode());
        assertTrue(sent("UpdateService", ENTRY_ID));
    }

    @Test
    void acceptingProxyHeadersRequiresAnEntryThatCanEnforceThem() {
        group.setDirectForwardMode(1);
        rule.setAcceptProxyProtocol(1);
        doReturn(rule).when(forwards).getById(rule.getId());
        NodeService nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        Node entry = nodes.getNodeById(ENTRY_ID);
        entry.setVersion("1.2.7");

        R unsupported = forwards.retryDeviceGroupSync(GROUP_ID, true, List.of(), null);
        assertNotEquals(0, unsupported.getCode());
        assertTrue(unsupported.getMsg().contains("1.2.9"));
        assertTrue(commands.isEmpty());

        rule.setAcceptProxyProtocol(0);
        assertEquals(0, forwards.retryDeviceGroupSync(GROUP_ID, true, List.of(), null).getCode());
        assertTrue(sent("UpdateService", ENTRY_ID));
        commands.clear();

        rule.setAcceptProxyProtocol(1);
        entry.setVersion("1.2.9");
        assertEquals(0, forwards.retryDeviceGroupSync(GROUP_ID, true, List.of(), null).getCode());
        JSONObject update = commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type"))).findFirst().orElseThrow();
        assertEquals(1, update.getJSONArray("data").getJSONObject(0).getJSONObject("metadata").getIntValue("proxyProtocol"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void outletProtocolUpdateWaitsForOfflineNodesAndPreservesPause(boolean running) throws Exception {
        group.setDirectForwardMode(1);
        rule.setStatus(running ? 1 : 0);
        rule.setExitProtocol("tls");
        doReturn(rule).when(forwards).getById(rule.getId());
        var old = resolver.resolveTunnel(rule);
        old.setProtocol("tls");
        var desired = new Tunnel();
        desired.setType(2);
        desired.setStatus(1);
        desired.setProtocol("wss");
        desired.setInNodeId(ENTRY_ID);
        desired.setOutNodeId(EXIT_ID);
        desired.setOutIp("192.0.2.2");
        when(resolver.resolveTunnel(null, GROUP_ID, 92L)).thenReturn(desired);
        doAnswer(call -> {
            saved = call.getArgument(0);
            return true;
        }).when(forwards).updateById(any(Forward.class));

        sessions.remove(EXIT_ID);
        assertNotEquals(0, forwards.retryDeviceGroupSync(92L, false, List.of(92L), null).getCode());
        assertNull(saved);
        assertTrue(commands.isEmpty());
        sessions.put(EXIT_ID, nodeSession(EXIT_ID));
        assertEquals(0, forwards.retryDeviceGroupSync(92L, false, List.of(92L), null).getCode());

        assertEquals("wss", saved.getExitProtocol());
        assertEquals(running ? 1 : 0, saved.getStatus());
        assertEquals(rule.getInPort(), saved.getInPort());
        assertEquals(rule.getOutPort(), saved.getOutPort());
        assertTrue(sent("DeleteService", ENTRY_ID));
        assertEquals(running, sent("AddService", ENTRY_ID));
    }

    @Test
    void unsuccessfulProtocolUpdateRestoresThePreviousListener() {
        group.setDirectForwardMode(1);
        rule.setExitProtocol("tls");
        doReturn(rule).when(forwards).getById(rule.getId());
        var old = resolver.resolveTunnel(rule);
        old.setProtocol("tls");
        old.setOutIp("192.0.2.2");
        var desired = new Tunnel();
        desired.setType(2);
        desired.setStatus(1);
        desired.setProtocol("wss");
        desired.setInNodeId(ENTRY_ID);
        desired.setOutNodeId(EXIT_ID);
        desired.setOutIp(old.getOutIp());
        when(resolver.resolveTunnel(null, GROUP_ID, 92L)).thenReturn(desired);
        nodeReply = command -> "AddService".equals(command.getString("type")) && command.getLongValue("nodeId") == EXIT_ID
                ? "listener failed" : "OK";

        assertNotEquals(0, forwards.retryDeviceGroupSync(92L, false, List.of(92L), null).getCode());
        var recovery = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("deployment:77"), recovery.capture(), anyList(), isNull());
        verify(forwards, never()).updateById(any(Forward.class));
        assertEquals("tls", rule.getExitProtocol());
        assertEquals(0, handleTask(recovery.getValue()).getCode());
        JSONObject update = commands.stream().filter(cmd -> "UpdateService".equals(cmd.getString("type"))
                && cmd.getLongValue("nodeId") == EXIT_ID).findFirst().orElseThrow();
        assertEquals("tls", update.getJSONArray("data").getJSONObject(0).getJSONObject("listener").getString("type"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void routeSyncDeploysTheNewBackupOrChainHop(boolean chain) throws Exception {
        group.setDirectForwardMode(1);
        rule.setExitProtocol(chain ? null : "tls");
        doReturn(rule).when(forwards).getById(rule.getId());
        ReflectionTestUtils.setField(forwards, "tunnelService", mock(TunnelService.class));
        Tunnel old = resolver.resolveTunnel(rule);
        old.setProtocol("tls");
        var desired = new Tunnel();
        desired.setType(2);
        desired.setStatus(1);
        desired.setProtocol("tls");
        desired.setInNodeId(ENTRY_ID);
        desired.setOutNodeId(EXIT_ID);
        desired.setOutIp("192.0.2.2");
        if (chain) {
            var oldHop = new ChainExitHop(EXIT_ID, 93L, 15001, "tls", "192.0.2.2");
            old.setChainHops(List.of(oldHop));
            rule.setChainHops(ChainExit.serialize(old.getChainHops()));
            desired.setChainHops(List.of(new ChainExitHop(EXIT_ID, 93L, null, "tls", "192.0.2.2"),
                    new ChainExitHop(NEW_EXIT_ID, 94L, null, "mwss", "192.0.2.3")));
        } else {
            desired.setBackupOutNodeIds(List.of(NEW_EXIT_ID));
            desired.setBackupOutIps(List.of("192.0.2.3"));
        }
        when(resolver.resolveTunnel(null, GROUP_ID, 92L)).thenReturn(desired);
        var nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        var newExit = new Node();
        newExit.setId(NEW_EXIT_ID);
        newExit.setPortSta(15005);
        newExit.setPortEnd(15100);
        when(nodes.getNodeById(NEW_EXIT_ID)).thenReturn(newExit);
        sessions.put(NEW_EXIT_ID, nodeSession(NEW_EXIT_ID));
        doAnswer(call -> {
            saved = call.getArgument(0);
            return true;
        }).when(forwards).updateById(any(Forward.class));

        assertEquals(0, forwards.retryDeviceGroupSync(92L, false, List.of(92L), null).getCode());

        assertEquals(rule.getInPort(), saved.getInPort());
        assertTrue(sent("AddService", NEW_EXIT_ID));
        if (chain) {
            var hops = ChainExit.parse(saved.getChainHops());
            assertEquals(2, hops.size());
            assertEquals(NEW_EXIT_ID, hops.get(1).getNodeId());
            assertEquals("mwss", hops.get(1).getProtocol());
            assertEquals(15005, hops.get(1).getPort());
        } else {
            assertEquals(String.valueOf(NEW_EXIT_ID), saved.getBackupOutNodeIds());
            assertEquals(15005, saved.getOutPort());
        }
    }

    @Test
    void retryRequiresDatagramProxySupportOnTheEntryNodeOnly() {
        group.setDirectForwardMode(1);
        rule.setSendProxyProtocol(3);
        doReturn(rule).when(forwards).getById(rule.getId());
        var nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        Node entry = nodes.getNodeById(ENTRY_ID);
        nodes.getNodeById(EXIT_ID).setVersion("1.2.7");
        entry.setVersion("1.2.7");
        Tunnel tunnel = resolver.resolveTunnel(rule);
        tunnel.setOutIp("192.0.2.2");
        tunnel.setProtocol("tls");

        R unsupported = forwards.retrySyncForward(rule.getId());
        assertNotEquals(0, unsupported.getCode());
        assertTrue(unsupported.getMsg().contains("1.2.9"));
        assertTrue(commands.isEmpty());

        rule.setSendProxyProtocol(2);
        assertEquals(0, forwards.retrySyncForward(rule.getId()).getCode());
        assertTrue(sent("UpdateService", ENTRY_ID));
        commands.clear();

        rule.setSendProxyProtocol(3);
        entry.setVersion("1.2.9");
        assertEquals(0, forwards.retrySyncForward(rule.getId()).getCode());
        assertTrue(sent("UpdateService", ENTRY_ID));
    }

    @Test
    void upgradeWaitsForTheNodeBeforeClaimingTheProtocolWasApplied() throws Exception {
        group.setDirectForwardMode(1);
        rule.setDeviceConfigSynced(false);
        doReturn(rule).when(forwards).getById(rule.getId());
        Tunnel desired = resolver.resolveTunnel(rule);
        desired.setProtocol("wss");
        desired.setOutIp("192.0.2.2");
        desired.setTcpListenAddr("");
        desired.setUdpListenAddr("");
        when(resolver.resolveTunnel(null, GROUP_ID, 92L)).thenReturn(desired);
        doAnswer(call -> {
            UpdateWrapper<?> update = call.getArgument(1);
            assertTrue(update.getSqlSet().contains("device_config_synced="));
            assertTrue(update.getSqlSet().contains("exit_protocol="));
            assertTrue(update.getParamNameValuePairs().containsValue("wss"));
            return true;
        }).when(forwards).update(isNull(), any());

        forwards.queueLegacyDeviceSync();
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("legacy-device:77"), payload.capture(),
                eq(List.of(ENTRY_ID, EXIT_ID)), isNull());
        sessions.remove(EXIT_ID);
        assertNotEquals(0, handleTask(payload.getValue()).getCode());
        assertTrue(commands.isEmpty());
        verify(forwards, never()).update(isNull(), any());
        sessions.put(EXIT_ID, nodeSession(EXIT_ID));
        assertEquals(0, handleTask(payload.getValue()).getCode());
        assertTrue(sent("UpdateService", ENTRY_ID));
        assertTrue(sent("UpdateService", EXIT_ID));
        verify(forwards).update(isNull(), any());
    }

    @Test
    void upgradeScanSkipsRulesAlreadySyncedOrInTheQueue() throws Exception {
        var jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE forward (id BIGINT PRIMARY KEY, name VARCHAR(100), tunnel_id INT, in_device_group_id BIGINT, "
                + "out_device_group_id BIGINT, chain_hops VARCHAR(1000), backup_out_node_ids VARCHAR(100), exit_protocol VARCHAR(20), "
                + "device_config_synced BOOLEAN)");
        jdbc.execute("CREATE TABLE task_queue (task_type VARCHAR(50), dedup_key VARCHAR(100))");
        jdbc.update("INSERT INTO forward (id, name, in_device_group_id, out_device_group_id, device_config_synced) VALUES "
                + "(77, 'legacy', 91, 92, FALSE), (78, 'synced', 91, 92, TRUE), (79, 'queued', 91, 92, FALSE)");
        jdbc.update("INSERT INTO task_queue VALUES ('FORWARD_SYNC', 'legacy-device:79')");
        var mybatis = new MybatisConfiguration();
        mybatis.addMapper(ForwardMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(mybatis);
        ReflectionTestUtils.setField(forwards, "baseMapper", new SqlSessionTemplate(factory.getObject()).getMapper(ForwardMapper.class));
        doCallRealMethod().when(forwards).list(any());
        Tunnel desired = resolver.resolveTunnel(rule);
        when(resolver.resolveTunnel(null, GROUP_ID, 92L)).thenReturn(desired);

        forwards.queueLegacyDeviceSync();

        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("legacy-device:77"), anyString(), eq(List.of(ENTRY_ID, EXIT_ID)), isNull());
        verify(tasks, never()).enqueue(eq("FORWARD_SYNC"), eq("legacy-device:78"), anyString(), anyList(), any());
        verify(tasks, never()).enqueue(eq("FORWARD_SYNC"), eq("legacy-device:79"), anyString(), anyList(), any());
    }

    @Test
    void restoredRuleKeepsItsLiveRelayAndReleasesTheDemoBackup() throws Exception {
        Tunnel demo = resolver.resolveTunnel(rule);
        demo.setBackupOutNodeIds(List.of(NEW_EXIT_ID));
        doReturn(rule).when(forwards).getById(rule.getId());
        forwards.queueRestoredRouteCleanup(rule.getId());
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), startsWith("ingress-cleanup:77:"), payload.capture(),
                eq(List.of(ENTRY_ID, EXIT_ID, NEW_EXIT_ID)), isNull());
        demo.setBackupOutNodeIds(List.of());
        sessions.put(NEW_EXIT_ID, nodeSession(NEW_EXIT_ID));

        assertEquals(0, handleTask(payload.getValue()).getCode());
        assertTrue(sent("DeleteService", NEW_EXIT_ID));
        assertFalse(sent("DeleteService", EXIT_ID));
        assertFalse(sent("DeleteService", ENTRY_ID));
    }

    @Test
    void restoringLegacyNodeSettingsRetriesProtocolBeforeRestoringTheProxy() {
        var handler = new NodeSettingsSyncTaskHandler();
        var nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        Node node = nodes.getNodeById(ENTRY_ID);
        node.setVersion("1.2.7");
        node.setHttp(0);
        node.setSettingsRevision(100L);
        when(nodes.getById(ENTRY_ID)).thenReturn(node);
        when(nodes.getOne(any())).thenReturn(node);
        ReflectionTestUtils.setField(handler, "nodeService", nodes);
        TaskQueue task = new TaskQueue();
        task.setPayload(JSONObject.toJSONString(Map.of("nodeId", ENTRY_ID, "restoreLegacyProxy", true)));

        nodeReply = command -> "temporary failure";
        assertNotEquals(0, handler.handle(task).getCode());
        assertTrue(sent("SetProtocol", ENTRY_ID));
        assertFalse(sent("SetProxy", ENTRY_ID));

        commands.clear();
        nodeReply = command -> "OK";
        assertEquals(0, handler.handle(task).getCode());
        assertEquals(List.of("SetProtocol", "SetProxy"), commands.stream().map(cmd -> cmd.getString("type")).toList());
        JSONObject protocol = commands.getFirst().getJSONObject("data");
        assertEquals(0, protocol.getIntValue("http"));
        assertFalse(protocol.containsKey("revision"));
        assertEquals("", commands.getLast().getJSONObject("data").getString("proxy"));
    }

    @Test
    void queuedNodeSettingsRetryReadsTheLatestVersionAndAcceptsAReconnectionAcknowledgement() {
        var handler = new NodeSettingsSyncTaskHandler();
        var nodes = (NodeService) ReflectionTestUtils.getField(forwards, "nodeService");
        Node node = nodes.getNodeById(ENTRY_ID);
        node.setVersion("1.2.9");
        node.setSettingsRevision(10L);
        node.setTls(1);
        when(nodes.getById(ENTRY_ID)).thenReturn(node);
        when(tasks.enqueue(eq("NODE_SETTINGS_SYNC"), eq(Long.toString(ENTRY_ID)), anyString(), eq(List.of(ENTRY_ID)), isNull()))
                .thenReturn(9L);
        ReflectionTestUtils.setField(handler, "nodeService", nodes);
        ReflectionTestUtils.setField(handler, "taskQueueService", tasks);
        handler.queue(ENTRY_ID);
        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("NODE_SETTINGS_SYNC"), eq(Long.toString(ENTRY_ID)), payload.capture(), eq(List.of(ENTRY_ID)), isNull());
        TaskQueue task = new TaskQueue();
        task.setPayload(payload.getValue());
        nodeReply = command -> "temporary write failure";
        assertNotEquals(0, handler.handle(task).getCode());
        node.setSettingsRevision(11L);
        nodeReply = command -> "OK";
        assertEquals(0, handler.handle(task).getCode());
        assertEquals(11L, commands.getLast().getJSONObject("data").getLongValue("revision"));
        int sent = commands.size();
        when(sessions.get(ENTRY_ID).getAttributes()).thenReturn(Map.of("nodeSettings", com.admin.common.dto.NodeSettingsSnapshot.from(node)));
        assertEquals(0, handler.handle(task).getCode());
        assertEquals(sent, commands.size());
    }

    private R handleTask(String payload) {
        TaskQueue item = new TaskQueue();
        item.setPayload(payload);
        var handler = new ForwardSyncTaskHandler();
        ReflectionTestUtils.setField(handler, "forwardService", forwards);
        return handler.handle(item);
    }

    @Test
    void changingThePolicyDuringDeploymentKeepsTheOriginalExit() {
        nodeReply = command -> {
            if ("AddService".equals(command.getString("type"))) {
                group.setDirectForwardMode(1);
            }
            return "OK";
        };

        assertNotEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 2, null).getCode());

        assertEquals(92L, rule.getOutDeviceGroupId());
        assertTrue(sent("AddService", ENTRY_ID));
        verify(forwards, never()).update(any(Forward.class), any());
        verify(tasks, never()).enqueue(anyString(), startsWith("ingress-cleanup:"), anyString(), anyList(), any());
        verify(tasks).dispatch(8L);
    }

    @Test
    void recoveryRestoresTheEntryWithoutDeletingItOrWaitingForTheOldExit() {
        sessions.remove(EXIT_ID);
        var entryDeletes = new AtomicInteger();
        nodeReply = command -> {
            if ("DeleteService".equals(command.getString("type"))) {
                entryDeletes.incrementAndGet();
                return "traffic checkpoint failed";
            }
            return "OK";
        };
        doReturn(rule).when(forwards).getById(rule.getId());

        assertNotEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 2, null).getCode());

        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).enqueue(eq("FORWARD_SYNC"), eq("deployment:77"), payload.capture(), anyList(), isNull());
        TaskQueue recovery = new TaskQueue();
        recovery.setPayload(payload.getValue());
        var handler = new ForwardSyncTaskHandler();
        ReflectionTestUtils.setField(handler, "forwardService", forwards);
        assertEquals(0, handler.handle(recovery).getCode());
        assertEquals(1, entryDeletes.get());
        assertTrue(sent("UpdateService", ENTRY_ID));
        assertFalse(sent("UpdateService", EXIT_ID));
    }

    @Test
    void demoPolicyRestoreLeavesUnrelatedEditsMadeDuringSyncIntact() {
        var jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE forward (id BIGINT PRIMARY KEY, name VARCHAR(100), status INT)");
        jdbc.update("INSERT INTO forward VALUES (77, 'demo rule', 1), (88, 'other rule', 1)");
        jdbc.execute("CREATE TABLE demo_change_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT, "
                + "table_name VARCHAR(40), row_id VARCHAR(40), before_json TEXT, after_json TEXT, created_time BIGINT)");
        var demo = new DemoChangeService(jdbc, new DataSourceTransactionManager(database), new FlowBillingHistory(jdbc));
        ReflectionTestUtils.setField(forwards, "demoChangeService", demo);
        group.setDirectForwardMode(0);
        rule.setOutDeviceGroupId(null);
        Tunnel direct = resolver.resolveTunnel(null, GROUP_ID, null);
        when(resolver.resolveTunnel(rule)).thenReturn(direct);
        nodeReply = command -> {
            if ("PauseService".equals(command.getString("type"))) {
                try (var separate = database.getConnection(); var statement = separate.createStatement()) {
                    statement.executeUpdate("UPDATE forward SET name = 'edited by another user' WHERE id = 88");
                } catch (java.sql.SQLException e) {
                    throw new IllegalStateException(e);
                }
            }
            return "OK";
        };
        doAnswer(call -> jdbc.update("UPDATE forward SET status = 0 WHERE id = 77") == 1)
                .when(forwards).update(isNull(), any());

        assertEquals(0, forwards.retryIngressPolicySync(GROUP_ID, 0, 55L).getCode());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM demo_change_log WHERE row_id = '77'", Integer.class));

        demo.restore(55L);

        assertEquals(1, jdbc.queryForObject("SELECT status FROM forward WHERE id = 77", Integer.class));
        assertEquals("edited by another user", jdbc.queryForObject("SELECT name FROM forward WHERE id = 88", String.class));
    }

    private boolean sent(String command, long nodeId) {
        return commands.stream().anyMatch(message -> command.equals(message.getString("type")) && message.getLongValue("nodeId") == nodeId);
    }
}
