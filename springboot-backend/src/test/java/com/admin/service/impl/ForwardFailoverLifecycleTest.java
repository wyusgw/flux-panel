package com.admin.service.impl;

import com.admin.common.dto.GostDto;
import com.admin.common.lang.R;
import com.admin.common.utils.TunnelResolver;
import com.admin.entity.DeviceGroup;
import com.admin.entity.Forward;
import com.admin.entity.Tunnel;
import com.admin.service.DeviceGroupService;
import com.admin.service.TaskQueueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForwardFailoverLifecycleTest {

    private static final String NAME = "7_5_-1";

    private ForwardServiceImpl service;
    private Forward forward;
    private Tunnel tunnel;

    @BeforeEach
    void setUp() {
        service = spy(new ForwardServiceImpl());
        forward = new Forward();
        forward.setId(7L);
        forward.setUserId(5);
        forward.setStatus(0);
        forward.setOutPort(2000);
        tunnel = new Tunnel();
        tunnel.setType(2);
        tunnel.setStatus(1);
        tunnel.setInNodeId(10L);
        tunnel.setOutNodeId(20L);
        tunnel.setOutIp("203.0.113.1");
        doNothing().when(service).restorePausedStatus(anyLong());
    }

    private GostDto gost(String msg) {
        GostDto dto = new GostDto();
        dto.setMsg(msg);
        return dto;
    }

    private boolean backupsChanged(Forward exist, Tunnel t) {
        return Boolean.TRUE.equals(ReflectionTestUtils.invokeMethod(service, "isBackupSetChanged", exist, t));
    }

    @Test
    void pausedRuleIsPausedAgainOnPrimaryAndEveryBackupExit() {
        tunnel.setBackupOutNodeIds(Arrays.asList(21L, 22L));
        doReturn(gost("OK")).when(service).pauseOnNode(anyLong(), anyString());
        doReturn(gost("OK")).when(service).pauseRemoteOnNode(anyLong(), anyString());

        R result = service.keepPausedAfterPush(forward, tunnel, NAME, R.ok());

        assertEquals(0, result.getCode());
        var order = inOrder(service);
        order.verify(service).pauseOnNode(10L, NAME);
        order.verify(service).pauseRemoteOnNode(20L, NAME);
        order.verify(service).pauseRemoteOnNode(21L, NAME);
        order.verify(service).pauseRemoteOnNode(22L, NAME);
    }

    @Test
    void aBackupThatCannotBePausedFailsTheRepausePushSoTheQueueRetries() {
        tunnel.setBackupOutNodeIds(Collections.singletonList(21L));
        doReturn(gost("OK")).when(service).pauseOnNode(anyLong(), anyString());
        doReturn(gost("OK")).when(service).pauseRemoteOnNode(20L, NAME);
        doReturn(gost("节点不在线")).when(service).pauseRemoteOnNode(21L, NAME);

        assertEquals(-1, service.keepPausedAfterPush(forward, tunnel, NAME, R.ok()).getCode());
    }

    @Test
    void ruleWithoutBackupsBehavesAsBefore() {
        doReturn(gost("OK")).when(service).pauseOnNode(anyLong(), anyString());
        doReturn(gost("OK")).when(service).pauseRemoteOnNode(anyLong(), anyString());

        assertEquals(0, service.keepPausedAfterPush(forward, tunnel, NAME, R.ok()).getCode());

        verify(service).pauseRemoteOnNode(20L, NAME);
        verify(service, never()).pauseRemoteOnNode(21L, NAME);
    }

    @Test
    void backupSetChangeIsDetectedOnlyForDeviceGroupForwards() {
        // 没有备用出口、规则上也没记录：没变化
        assertFalse(backupsChanged(forward, tunnel));

        // 规则创建时没有故障转移，之后出口设备组配置了：变了，需要重建
        tunnel.setBackupOutNodeIds(Arrays.asList(21L, 22L));
        assertTrue(backupsChanged(forward, tunnel));

        // 规则上记录的和当前一致：没变化
        forward.setBackupOutNodeIds("21,22");
        assertFalse(backupsChanged(forward, tunnel));

        // 顺序不同也算变化（优先级变了）
        forward.setBackupOutNodeIds("22,21");
        assertTrue(backupsChanged(forward, tunnel));

        // 故障转移被取消
        tunnel.setBackupOutNodeIds(Collections.emptyList());
        assertTrue(backupsChanged(forward, tunnel));
        forward.setBackupOutNodeIds(null);
        assertFalse(backupsChanged(forward, tunnel));
    }

    @Test
    void explicitTunnelForwardsNeverCountAsBackupChange() {
        tunnel.setId(3L);
        tunnel.setBackupOutNodeIds(Arrays.asList(21L));
        assertFalse(backupsChanged(forward, tunnel));

        Tunnel synthetic = new Tunnel();
        synthetic.setBackupOutNodeIds(Arrays.asList(21L));
        forward.setTunnelId(3);
        assertFalse(backupsChanged(forward, synthetic));
    }

    @Test
    void nodeAddressChangeDispatchesRulesUsingItAsMainBackupOrChainExit() {
        DeviceGroupService groups = mock(DeviceGroupService.class);
        TunnelResolver resolver = mock(TunnelResolver.class);
        TaskQueueService queue = mock(TaskQueueService.class);
        ReflectionTestUtils.setField(service, "deviceGroupService", groups);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        ReflectionTestUtils.setField(service, "taskQueueService", queue);
        DeviceGroup group = new DeviceGroup();
        group.setId(100L);
        when(groups.list(any())).thenReturn(List.of(group));
        when(resolver.resolveTunnel(any(Forward.class))).thenReturn(tunnel);
        when(queue.enqueue(eq("FORWARD_SYNC"), anyString(), anyString(), any(), isNull()))
                .thenAnswer(invocation -> Long.valueOf(invocation.<String>getArgument(1)));

        Forward legacy = rule(1L, null);
        legacy.setTunnelId(200);
        Forward primary = rule(2L, 100L);
        Forward backup = rule(3L, 101L);
        backup.setBackupOutNodeIds("20,30");
        Forward chain = rule(4L, 102L);
        chain.setChainHops("[{\"nodeId\":20,\"groupId\":100,\"port\":2000,\"protocol\":\"tls\"}]");
        Forward unrelated = rule(5L, 101L);
        unrelated.setBackupOutNodeIds("201,30");
        doReturn(List.of(legacy, primary, backup, chain, unrelated)).when(service).list(any());

        service.syncForNodeAddressChange(20L, List.of(200L));

        for (long id : List.of(1L, 2L, 3L, 4L)) {
            verify(queue).dispatch(id);
        }
        verify(queue, never()).dispatch(5L);
    }

    private Forward rule(long id, Long exitGroupId) {
        Forward rule = new Forward();
        rule.setId(id);
        rule.setOutDeviceGroupId(exitGroupId);
        return rule;
    }
}
