package com.admin.service.impl;

import com.admin.common.dto.GostDto;
import com.admin.common.lang.R;
import com.admin.common.utils.TunnelResolver;
import com.admin.entity.Forward;
import com.admin.entity.Tunnel;
import com.admin.entity.TaskQueue;
import com.admin.service.NodeService;
import com.admin.service.UserService;
import com.admin.service.TaskQueueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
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

    @BeforeEach
    void setUp() {
        service = spy(new ForwardServiceImpl());
        taskQueue = mock(TaskQueueService.class);
        ReflectionTestUtils.setField(service, "taskQueueService", taskQueue);
        updated = new Forward();
        updated.setId(7L);
        updated.setUserId(5);
        tunnel = new Tunnel();
        tunnel.setType(1);
        tunnel.setInNodeId(10L);
        doReturn(true).when(service).updateById(any(Forward.class));
        doNothing().when(service).restorePausedStatus(anyLong());
    }

    private Forward exist(int status) {
        Forward forward = new Forward();
        forward.setStatus(status);
        return forward;
    }

    private GostDto gost(String msg) {
        GostDto dto = new GostDto();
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
        doReturn(gost("OK")).when(service).pauseOnNode(anyLong(), anyString());

        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.ok());

        assertEquals(0, result.getCode());
        assertEquals(0, updated.getStatus());
        verify(service).pauseOnNode(10L, NAME);
        verify(service).updateById(updated);
        assertEquals(0, enqueued());
    }

    @Test
    void pauseFailureSavesTheEditAndQueuesARetry() {
        doReturn(gost("节点不在线")).when(service).pauseOnNode(anyLong(), anyString());

        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.ok());

        assertEquals(0, result.getCode());
        assertTrue(result.getMsg().contains("离线"), "前端靠「离线」字样显示醒目提示");
        assertEquals(0, updated.getStatus());
        verify(service).updateById(updated);
        assertEquals(1, enqueued());
    }

    @Test
    void offlineNodeKeepsPausedStatusWhileSavingAndQueueing() {
        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.err("节点不在线"));

        assertEquals(0, result.getCode());
        assertEquals(0, updated.getStatus());
        assertEquals(1, enqueued());
        verify(service, never()).pauseOnNode(any(), anyString());
    }

    @Test
    void offlineNodeStillSavesRunningRuleAsRunning() {
        service.saveUpdatedForward(updated, exist(1), tunnel, false, NAME, R.err("节点不在线"));

        assertEquals(1, updated.getStatus());
        assertEquals(1, enqueued());
    }

    @Test
    void offlineTunnelChangeDoesNotSaveNewPathOrChangeTheOldState() {
        R result = service.saveUpdatedForward(updated, exist(0), tunnel, true, NAME, R.err("节点不在线"));

        assertEquals(-1, result.getCode());
        assertEquals("节点不在线", result.getMsg());
        verify(service, never()).updateById(any(Forward.class));
        verify(service, never()).restorePausedStatus(anyLong());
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

        R result = ReflectionTestUtils.invokeMethod(service, "updateGostServicesWithTunnelChange",
                previous, updated, tunnel, null, null, null);

        assertEquals(-1, result.getCode());
        assertEquals("节点 99 不在线，请等相关节点上线后再切换转发路径", result.getMsg());
        verify(service, never()).updateById(any(Forward.class));
        verify(resolver, never()).resolveUserTunnel(any(), any(Forward.class));
        assertEquals(0, enqueued());
    }

    @Test
    void failedPushOfPausedRuleRestoresPausedStatus() {
        updated.setStatus(-1); // updateGostServices 失败时改成的异常状态

        R result = service.saveUpdatedForward(updated, exist(0), tunnel, false, NAME, R.err("端口被占用"));

        assertEquals("端口被占用", result.getMsg());
        assertEquals(0, updated.getStatus());
        verify(service).restorePausedStatus(7L);
    }

    @Test
    void failedPushOfRunningRuleKeepsErrorStatus() {
        updated.setStatus(-1);

        R result = service.saveUpdatedForward(updated, exist(1), tunnel, false, NAME, R.err("端口被占用"));

        assertEquals("端口被占用", result.getMsg());
        assertEquals(-1, updated.getStatus());
        verify(service, never()).restorePausedStatus(eq(7L));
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
