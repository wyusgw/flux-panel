package com.admin.service.impl;

import com.admin.common.dto.FluxNodeDto;
import com.admin.common.lang.R;
import com.admin.common.utils.TunnelResolver;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.PackagePlan;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.entity.UserTunnel;
import com.admin.service.NodeService;
import com.admin.service.PackagePlanService;
import com.admin.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ForwardRetryPausedTest {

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
    }

    private FluxNodeDto fluxNode(String msg) {
        FluxNodeDto dto = new FluxNodeDto();
        dto.setMsg(msg);
        return dto;
    }

    @Test
    void pausedRuleIsPausedAgainOnBothNodesAfterPush() {
        doReturn(fluxNode("OK")).when(service).pauseOnNode(anyLong(), anyString());
        doReturn(fluxNode("OK")).when(service).pauseRemoteOnNode(anyLong(), anyString());

        R result = service.pauseOnNodes(tunnel, NAME);

        assertEquals(0, result.getCode());
        var order = inOrder(service);
        order.verify(service).pauseOnNode(10L, NAME);
        order.verify(service).pauseRemoteOnNode(20L, NAME);
    }

    @Test
    void portForwardOnlyPausesEntryNode() {
        tunnel.setType(1);
        doReturn(fluxNode("OK")).when(service).pauseOnNode(anyLong(), anyString());

        assertEquals(0, service.pauseOnNodes(tunnel, NAME).getCode());

        verify(service, never()).pauseRemoteOnNode(any(), anyString());
    }

    @Test
    void pauseFailureIsReportedSoTheQueueRetries() {
        doReturn(fluxNode("节点不在线")).when(service).pauseOnNode(anyLong(), anyString());
        assertNotEquals(0, service.pauseOnNodes(tunnel, NAME).getCode());

        doReturn(fluxNode("OK")).when(service).pauseOnNode(anyLong(), anyString());
        doReturn(fluxNode("节点不在线")).when(service).pauseRemoteOnNode(anyLong(), anyString());
        assertNotEquals(0, service.pauseOnNodes(tunnel, NAME).getCode());
    }

    /** 走真实的 retrySyncForward，节点会话未连接 */
    private R retryWithOfflineNodes() {
        TunnelResolver resolver = mock(TunnelResolver.class);
        NodeService nodeService = mock(NodeService.class);
        Node node = new Node();
        node.setId(10L);
        when(nodeService.getNodeById(any())).thenReturn(node);
        when(resolver.resolveTunnel(forward)).thenReturn(tunnel);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        ReflectionTestUtils.setField(service, "nodeService", nodeService);
        ReflectionTestUtils.setField(service, "userService", mock(com.admin.service.UserService.class));
        doReturn(forward).when(service).getById(7L);
        doReturn(true).when(service).updateById(any(Forward.class));
        return service.retrySyncForward(7L);
    }

    @Test
    void retryOfPausedRuleWithOfflineNodeStaysPaused() {
        R result = retryWithOfflineNodes();

        assertNotEquals(0, result.getCode());
        assertEquals(0, forward.getStatus());
        verify(service).pauseOnNode(10L, "7_5_0");
        verify(service).pauseRemoteOnNode(20L, "7_5_0");
        verify(service, never()).updateById(any(Forward.class));
    }

    @Test
    void retryOfRunningRuleDoesNotTouchPauseHandling() {
        forward.setStatus(1);
        doNothing().when(service).restoreActiveStatus(anyLong());

        R result = retryWithOfflineNodes();

        assertNotEquals(0, result.getCode());
        verify(service, never()).pauseOnNode(any(), anyString());
        // 节点只是离线：运行中的规则不能停留在异常，改回运行中（页面显示未同步），等节点上线再推送
        assertEquals(1, forward.getStatus());
        verify(service).restoreActiveStatus(7L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retryPausesTheRuleIfAccountOrGrantQuotaIsExhausted(boolean grantExhausted) {
        forward.setStatus(1);
        forward.setTunnelId(3);
        tunnel.setType(1);
        User owner = new User();
        owner.setRoleId(1);
        owner.setStatus(1);
        owner.setPackageId(2L);
        owner.setFlow(1L);
        owner.setInFlow(grantExhausted ? 0L : User.BYTES_PER_GB);
        UserTunnel grant = new UserTunnel();
        grant.setId(77);
        grant.setStatus(1);
        grant.setFlow(1L);
        grant.setInFlow(grantExhausted ? User.BYTES_PER_GB : 0L);
        TunnelResolver resolver = mock(TunnelResolver.class);
        UserService users = mock(UserService.class);
        PackagePlanService plans = mock(PackagePlanService.class);
        NodeService nodes = mock(NodeService.class);
        when(resolver.resolveTunnel(forward)).thenReturn(tunnel);
        when(resolver.resolveUserTunnel(5, forward)).thenReturn(grant);
        when(users.getById(5)).thenReturn(owner);
        when(plans.getById(2L)).thenReturn(new PackagePlan());
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        ReflectionTestUtils.setField(service, "userService", users);
        ReflectionTestUtils.setField(service, "packagePlanService", plans);
        doReturn(forward).when(service).getById(7L);
        doReturn(true).when(service).update(isNull(), any());
        doReturn(fluxNode("OK")).when(service).pauseOnNode(10L, "7_5_77");

        assertEquals(0, service.retrySyncForward(7L).getCode());

        verify(service).pauseOnNode(10L, "7_5_77");
        verify(nodes, never()).getNodeById(any());
    }
}
