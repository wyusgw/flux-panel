package com.admin.controller;

import com.admin.common.utils.TunnelResolver;
import com.admin.common.lang.R;
import com.admin.entity.Forward;
import com.admin.entity.PackagePlan;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.entity.UserTunnel;
import com.admin.service.ForwardService;
import com.admin.service.PackagePlanService;
import com.admin.service.UserService;
import com.admin.service.UserTunnelService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FlowPauseTest {

    private FlowController controller;
    private TunnelResolver resolver;
    private ForwardService forwardService;
    private Tunnel tunnel;

    @BeforeEach
    void setUp() {
        controller = spy(new FlowController());
        resolver = mock(TunnelResolver.class);
        forwardService = mock(ForwardService.class);
        controller.tunnelResolver = resolver;
        controller.forwardService = forwardService;
        tunnel = new Tunnel();
        tunnel.setInNodeId(10L);
        when(resolver.resolveTunnel(any(Forward.class))).thenReturn(tunnel);
        when(forwardService.pauseForwardForPolicy(any(), any())).thenReturn(R.ok());
    }

    private Forward forward(long id, int status) {
        Forward forward = new Forward();
        forward.setId(id);
        forward.setName("rule-" + id); // Forward 的 equals 不含父类的 id，靠名称区分，否则下面按规则打桩会串
        forward.setUserId(5);
        forward.setStatus(status);
        return forward;
    }

    private UserTunnel userTunnel(int id) {
        UserTunnel userTunnel = new UserTunnel();
        userTunnel.setId(id);
        return userTunnel;
    }

    @Test
    void onlyTheReportingRuleCarriesTheReportedServiceName() {
        Forward reported = forward(1L, 1);
        Forward deviceGroupRule = forward(2L, 1);
        Forward tunnelRule = forward(3L, 1);
        Forward adminStyleRule = forward(4L, 1);
        controller.pauseService(Arrays.asList(reported, deviceGroupRule, tunnelRule, adminStyleRule), "1_5_-1");

        verify(forwardService).pauseForwardForPolicy(1L, "1_5_-1");
        verify(forwardService).pauseForwardForPolicy(2L, null);
        verify(forwardService).pauseForwardForPolicy(3L, null);
        verify(forwardService).pauseForwardForPolicy(4L, null);
    }

    @Test
    void alreadyPausedRuleIsSkippedUnlessItIsStillReportingTraffic() {
        Forward stillRunning = forward(1L, 0);
        Forward paused = forward(2L, 0);

        controller.pauseService(Arrays.asList(stillRunning, paused), "1_5_-1");

        verify(forwardService).pauseForwardForPolicy(1L, "1_5_-1");
        verify(forwardService, never()).pauseForwardForPolicy(org.mockito.ArgumentMatchers.eq(2L), any());
    }

    @Test
    void reportedNameMustMatchTheWholeRuleId() {
        // 规则 1 上报时不能把规则 12 当成自己
        assertTrue(FlowController.shouldPause(forward(1L, 0), "1_5_-1"));
        assertFalse(FlowController.shouldPause(forward(12L, 0), "1_5_-1"));
    }

    @Test
    void onlyRealAdminOwnersSkipLimits() {
        com.admin.entity.User admin = new com.admin.entity.User();
        admin.setRoleId(0);
        com.admin.entity.User normal = new com.admin.entity.User();
        normal.setRoleId(1);
        assertTrue(FlowController.isAdminOwner(admin));
        assertFalse(FlowController.isAdminOwner(normal));
        assertFalse(FlowController.isAdminOwner(new com.admin.entity.User()));
        assertFalse(FlowController.isAdminOwner(null));
    }

    private String upload(String name, long reportingNode) {
        com.admin.common.dto.FlowDto flow = new com.admin.common.dto.FlowDto();
        flow.setN(name);
        flow.setU(10L);
        flow.setD(20L);
        return org.springframework.test.util.ReflectionTestUtils.invokeMethod(controller, "processFlowData", flow, reportingNode);
    }

    @Test
    void reportOnTheSameEntryWaitsForTheNewDeployment() {
        when(forwardService.hasPendingDeploymentEntry(7L, 10L)).thenReturn(true);

        assertEquals("retry", upload("7_5_0_tcp", 10L));

        verify(forwardService, never()).getById(any());
        verify(controller, never()).pauseStrayService(any(), anyString());
    }

    @Test
    void reportFromANodeNoLongerCarryingTheRuleIsNotBilledAndThatServiceIsPaused() {
        doNothing().when(controller).pauseStrayService(any(), anyString());
        when(forwardService.getById("7")).thenReturn(forward(7L, 1));

        assertEquals("ok", upload("7_5_-1_tcp", 99L));

        verify(controller).pauseStrayService(99L, "7_5_-1");
        verify(forwardService, never()).update(any(), any());
    }

    @Test
    void reportWithSomeoneElsesUserIdPausesNothing() {
        when(forwardService.getById("7")).thenReturn(forward(7L, 1));

        assertEquals("ok", upload("7_6_-1_tcp", 99L));

        verify(controller, never()).pauseStrayService(any(), anyString());
    }

    @Test
    void errorStatusRuleIsStillPaused() {
        assertTrue(FlowController.shouldPause(forward(2L, -1), "1_5_-1"));
    }

    @Test
    void disabledGrantWithoutLegacyQuotaStillPausesRules() {
        UserTunnelService grants = mock(UserTunnelService.class);
        controller.userTunnelService = grants;
        UserTunnel grant = userTunnel(77);
        grant.setTunnelId(4);
        grant.setStatus(1);
        when(grants.getById("77")).thenReturn(grant);
        when(forwardService.list(any())).thenReturn(Collections.singletonList(forward(2L, 1)));

        controller.checkUserTunnelRelatedLimits("77", "2_5_77", "5");
        verify(forwardService, never()).pauseForwardForPolicy(any(), any());

        grant.setStatus(0);
        controller.checkUserTunnelRelatedLimits("77", "2_5_77", "5");
        verify(forwardService).pauseForwardForPolicy(2L, "2_5_77");
    }

    @Test
    void exhaustedAccountAndTunnelGrantPauseThroughTheirOwnQuotaRechecks() {
        controller.userService = mock(UserService.class);
        controller.userTunnelService = mock(UserTunnelService.class);
        controller.packagePlanService = mock(PackagePlanService.class);
        User owner = new User();
        owner.setRoleId(1);
        owner.setStatus(1);
        owner.setPackageId(3L);
        owner.setFlow(1L);
        owner.setInFlow(User.BYTES_PER_GB);
        UserTunnel grant = userTunnel(77);
        grant.setTunnelId(4);
        grant.setStatus(1);
        grant.setFlow(1L);
        grant.setInFlow(User.BYTES_PER_GB);
        when(controller.userService.getById("5")).thenReturn(owner);
        when(controller.packagePlanService.getById(3L)).thenReturn(new PackagePlan());
        when(controller.userTunnelService.getById("77")).thenReturn(grant);
        when(forwardService.list(any())).thenReturn(Collections.singletonList(forward(2L, 1)));
        when(forwardService.pauseForwardForExhaustedQuota(any(), any(), any(), any())).thenReturn(R.ok());

        ReflectionTestUtils.invokeMethod(controller, "checkUserRelatedLimits", "5", "2_5_77");
        controller.checkUserTunnelRelatedLimits("77", "2_5_77", "5");

        verify(forwardService).pauseForwardForExhaustedQuota(2L, 5, null, "2_5_77");
        verify(forwardService).pauseForwardForExhaustedQuota(2L, 5, 77, "2_5_77");
        verify(forwardService, never()).pauseForwardForPolicy(any(), any());
    }
}
