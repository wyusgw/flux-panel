package com.admin.service.impl;

import com.admin.common.dto.FluxNodeDto;
import com.admin.common.lang.R;
import com.admin.common.utils.TunnelResolver;
import com.admin.entity.Forward;
import com.admin.entity.Tunnel;
import com.admin.entity.TaskQueue;
import com.admin.service.NodeService;
import com.admin.service.UserService;
import com.admin.service.TaskQueueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForwardEditKeepsStateTest {

    private static final String NAME = "7_5_-1";

    private ForwardServiceImpl service;
    private TaskQueueService taskQueue;
    private Forward updated;
    private Tunnel tunnel;
    private EmbeddedDatabase database;

    @BeforeEach
    void setUp() {
        service = spy(new ForwardServiceImpl());
        taskQueue = mock(TaskQueueService.class);
        ReflectionTestUtils.setField(service, "taskQueueService", taskQueue);
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        ReflectionTestUtils.setField(service, "transactionTemplate",
                new TransactionTemplate(new DataSourceTransactionManager(database)));
        when(taskQueue.enqueue(anyString(), anyString(), anyString(), any(), any())).thenReturn(8L);
        updated = new Forward();
        updated.setId(7L);
        updated.setUserId(5);
        tunnel = new Tunnel();
        tunnel.setType(1);
        tunnel.setInNodeId(10L);
        doReturn(true).when(service).updateById(any(Forward.class));
        doReturn(true).when(service).update(eq(null), any());
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private Forward exist(int status) {
        Forward forward = new Forward();
        forward.setId(updated.getId());
        forward.setStatus(status);
        return forward;
    }

    private FluxNodeDto fluxNode(String msg) {
        FluxNodeDto dto = new FluxNodeDto();
        dto.setMsg(msg);
        return dto;
    }

    private int enqueued() {
        return (int) mockingDetails(taskQueue).getInvocations().stream()
                .filter(call -> call.getMethod().getName().equals("enqueue")).count();
    }

    @Test
    void runningRuleStaysRunningAndIsNotPaused() {
        R result = service.saveUpdatedForward(updated, exist(1), tunnel, false, NAME, R.ok());

        assertEquals(0, result.getCode());
        assertEquals(1, updated.getStatus());
        verify(service, never()).pauseOnNode(any(), anyString());
    }

    @Test
    void errorRuleBecomesRunningAfterSuccessfulPush() {
        service.saveUpdatedForward(updated, exist(-1), tunnel, false, NAME, R.ok());

        assertEquals(1, updated.getStatus());
    }

    @Test
    void pausedRuleIsSavedPausedAndPausedAgainOnTheNode() {
        doReturn(fluxNode("OK")).when(service).pauseOnNode(anyLong(), anyString());

        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.ok());

        assertEquals(0, result.getCode());
        assertEquals(0, updated.getStatus());
        verify(service).pauseOnNode(10L, NAME);
        verify(service).updateById(updated);
        assertEquals(0, enqueued());
    }

    @Test
    void pauseFailureSavesTheEditAndQueuesARetry() {
        doReturn(fluxNode("节点不在线")).when(service).pauseOnNode(anyLong(), anyString());
        assertEquals(0, service.registerPausedEditRecovery(exist(0), Set.of(10L)).getCode());

        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.ok());

        assertEquals(0, result.getCode());
        assertTrue(result.getMsg().contains("离线"), "前端靠「离线」字样显示醒目提示");
        assertEquals(0, updated.getStatus());
        verify(service).updateById(updated);
        assertEquals(1, enqueued());
    }

    @Test
    void offlineNodeKeepsPausedStatusWhileSavingAndQueueing() {
        assertEquals(0, service.registerPausedEditRecovery(exist(0), Set.of(10L)).getCode());
        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.err("节点不在线"));

        assertEquals(0, result.getCode());
        assertEquals(0, updated.getStatus());
        assertEquals(1, enqueued());
        verify(service, never()).pauseOnNode(any(), anyString());
    }

    @Test
    void offlineNodeStillSavesRunningRuleAsRunning() {
        R result = service.saveUpdatedForward(updated, exist(1), tunnel, false, NAME, R.err("节点不在线"));

        assertEquals(0, result.getCode());
        assertEquals(1, updated.getStatus());
        assertEquals(1, enqueued());
    }

    @Test
    void offlineEditRollsBackItsChangesWhenQueueRegistrationFails() {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE forwarding (name VARCHAR(30))");
        jdbc.execute("INSERT INTO forwarding VALUES ('original')");
        doAnswer(call -> jdbc.update("UPDATE forwarding SET name = 'edited'") == 1)
                .when(service).updateById(updated);
        when(taskQueue.enqueue(anyString(), anyString(), anyString(), any(), any())).thenReturn(null);

        R result = service.saveUpdatedForward(updated, exist(1), tunnel, false, NAME, R.err("节点不在线"));

        assertNotEquals(0, result.getCode());
        assertEquals("original", jdbc.queryForObject("SELECT name FROM forwarding", String.class));
    }

    @Test
    void offlineTunnelChangeDoesNotSaveNewPathOrChangeTheOldState() {
        R result = service.saveUpdatedForward(updated, exist(0), tunnel, true, NAME, R.err("节点不在线"));

        assertEquals(-1, result.getCode());
        assertEquals("节点不在线", result.getMsg());
        verify(service, never()).updateById(any(Forward.class));
        assertEquals(0, enqueued());
    }

    @Test
    void pathSwitchChecksOldNodesBeforeRemovingAnyService() {
        Forward previous = exist(1);
        Tunnel oldTunnel = new Tunnel();
        oldTunnel.setInNodeId(99L);
        oldTunnel.setType(1);
        TunnelResolver resolver = mock(TunnelResolver.class);
        doReturn(oldTunnel).when(resolver).resolveTunnel(previous);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);

        R result = ReflectionTestUtils.invokeMethod(service, "switchForwardDeployment",
                previous, updated, tunnel, null, null, null, NAME);

        assertEquals(-1, result.getCode());
        assertEquals("节点 99 不在线，请等相关节点上线后再切换转发路径", result.getMsg());
        verify(service, never()).updateById(any(Forward.class));
        verify(resolver, never()).resolveUserTunnel(any(), any(Forward.class));
        assertEquals(0, enqueued());
    }

    @Test
    void switchedPausedRuleRetainsTheRecoveryWhenTheNewNodeDoesNotPause() {
        Forward previous = exist(0);
        previous.setUserId(5);
        previous.setOutDeviceGroupId(3L);
        updated.setOutDeviceGroupId(4L);
        TunnelResolver resolver = mock(TunnelResolver.class);
        when(resolver.resolveTunnel(previous)).thenReturn(tunnel);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        doReturn(true).when(service).isDeploymentNodeOnline(anyLong());
        doReturn(R.ok()).when(service).replaceForwardDeployment(previous, tunnel, updated, tunnel, null, null, null);
        doReturn(fluxNode("节点不在线")).when(service).pauseOnNode(anyLong(), anyString());

        R result = ReflectionTestUtils.invokeMethod(service, "switchForwardDeployment",
                previous, updated, tunnel, null, null, null, NAME);

        assertEquals(0, result.getCode());
        assertEquals(java.util.Map.of("syncPending", true), result.getData());
        verify(taskQueue).dispatch(8L);
        verify(taskQueue, never()).removeByTypeAndKey("FORWARD_SYNC", "deployment:7");
    }

    @Test
    void staleStrayReportCannotPauseTheCurrentEntry() {
        TunnelResolver resolver = mock(TunnelResolver.class);
        when(resolver.resolveTunnel(updated)).thenReturn(tunnel);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        doReturn(updated).when(service).getById("7");

        assertEquals("OK", service.pauseStrayReportedService(10L, NAME).getMsg());
    }

    @Test
    void successfulNodeSwitchWithFailedDatabaseWriteDispatchesDurableRecovery() {
        Forward previous = exist(1);
        previous.setTunnelId(3);
        previous.setUserId(5);
        updated.setTunnelId(4);
        Tunnel oldTunnel = new Tunnel();
        oldTunnel.setType(1);
        oldTunnel.setInNodeId(99L);
        TunnelResolver resolver = mock(TunnelResolver.class);
        when(resolver.resolveTunnel(previous)).thenReturn(oldTunnel);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        com.admin.service.FlowBillingHistory history = mock(com.admin.service.FlowBillingHistory.class);
        ReflectionTestUtils.setField(service, "flowBillingHistory", history);
        doReturn(true).when(service).isDeploymentNodeOnline(anyLong());
        doReturn(R.ok()).when(service).replaceForwardDeployment(previous, oldTunnel, updated, tunnel, null, null, null);
        doReturn(false).when(service).updateById(updated);

        R result = ReflectionTestUtils.invokeMethod(service, "switchForwardDeployment",
                previous, updated, tunnel, null, null, null, NAME);

        assertNotEquals(0, result.getCode());
        assertTrue(result.getMsg().contains("旧路径恢复任务"));
        var order = org.mockito.Mockito.inOrder(taskQueue, service);
        order.verify(taskQueue).enqueue(eq("FORWARD_SYNC"), eq("deployment:7"), anyString(), any(), eq(null));
        order.verify(service).replaceForwardDeployment(previous, oldTunnel, updated, tunnel, null, null, null);
        order.verify(taskQueue).dispatch(8L);
        verify(taskQueue, never()).removeByTypeAndKey("FORWARD_SYNC", "deployment:7");
    }

    @Test
    void failedPushOfPausedRuleLeavesTheSavedRulePaused() {
        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.err("端口被占用"));

        assertEquals("端口被占用", result.getMsg());
        assertEquals(0, updated.getStatus());
        verify(service, never()).update(eq(null), any());
    }

    @Test
    void failedPushOfRunningRuleKeepsErrorStatus() {
        updated.setStatus(-1);

        R result = service.saveUpdatedForward(updated, exist(1), tunnel, false, NAME, R.err("端口被占用"));

        assertEquals("端口被占用", result.getMsg());
        assertEquals(-1, updated.getStatus());
        verify(service).update(eq(null), any());
    }

    private String groupError(int roleId, Long groupId, Long currentGroupId) throws Exception {
        com.admin.service.ForwardGroupService groups = mock(com.admin.service.ForwardGroupService.class);
        com.admin.entity.ForwardGroup own = new com.admin.entity.ForwardGroup();
        own.setUserId(5);
        com.admin.entity.ForwardGroup other = new com.admin.entity.ForwardGroup();
        other.setUserId(6);
        org.mockito.Mockito.when(groups.getById(1L)).thenReturn(own);
        org.mockito.Mockito.when(groups.getById(2L)).thenReturn(other);
        ReflectionTestUtils.setField(service, "forwardGroupService", groups);
        Class<?> infoClass = Class.forName("com.admin.service.impl.ForwardServiceImpl$UserInfo");
        java.lang.reflect.Constructor<?> constructor = infoClass.getDeclaredConstructor(Integer.class, Integer.class, String.class);
        constructor.setAccessible(true);
        Object info = constructor.newInstance(5, roleId, "u");
        java.lang.reflect.Method method = ForwardServiceImpl.class.getDeclaredMethod("forwardGroupError", infoClass, Long.class, Long.class);
        method.setAccessible(true);
        return (String) method.invoke(service, info, groupId, currentGroupId);
    }

    @Test
    void userCanOnlyPutRulesIntoTheirOwnGroup() throws Exception {
        assertEquals(null, groupError(1, 1L, null));
        assertEquals("分组不存在", groupError(1, 2L, null));
        assertEquals("分组不存在", groupError(1, 99L, null));
        assertEquals(null, groupError(1, null, null));
        assertEquals(null, groupError(1, 0L, null));
        // 分组没变不检查，已有规则照常编辑；管理员不受限
        assertEquals(null, groupError(1, 2L, 2L));
        assertEquals(null, groupError(0, 2L, null));
    }

    @Test
    void unchangedTunnelEditRetriesPendingRuleSync() {
        updated.setTunnelId(3);
        updated.setStatus(1);
        tunnel.setStatus(1);
        TunnelResolver resolver = mock(TunnelResolver.class);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        ReflectionTestUtils.setField(service, "nodeService", mock(NodeService.class));
        ReflectionTestUtils.setField(service, "userService", mock(UserService.class));
        when(resolver.resolveTunnel(updated)).thenReturn(tunnel);
        doReturn(updated).when(service).getById(7L);
        TaskQueue pending = new TaskQueue();
        pending.setPayload("{\"forwardId\":7}");
        when(taskQueue.getOne(any())).thenReturn(null, pending);

        assertEquals("入口节点不存在", service.syncForwardForTunnel(7L, 3, true).getMsg());
        assertEquals("入口节点不存在", service.syncForwardForTunnel(7L, 3, false).getMsg());
        assertEquals(2, enqueued());
    }
}
