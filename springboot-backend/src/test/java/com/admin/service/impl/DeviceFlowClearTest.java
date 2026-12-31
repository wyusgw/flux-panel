package com.admin.service.impl;

import com.admin.common.lang.R;
import com.admin.common.annotation.RequireRole;
import com.admin.common.utils.MenuPermission;
import com.admin.controller.DeviceGroupController;
import com.admin.entity.DeviceGroup;
import com.admin.entity.NodeTrafficCycle;
import com.admin.service.NodeTrafficCycleService;
import com.admin.service.ViteConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DeviceFlowClearTest {

    private NodeTrafficCycleServiceImpl cycles() {
        NodeTrafficCycleServiceImpl service = spy(new NodeTrafficCycleServiceImpl());
        ReflectionTestUtils.setField(service, "viteConfigService", mock(ViteConfigService.class));
        doReturn(null).when(service).getOne(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        doReturn(true).when(service).saveOrUpdate(any(NodeTrafficCycle.class));
        return service;
    }

    @Test
    void clearingResetsTheTotalButKeepsTheCounterBaseline() {
        NodeTrafficCycleServiceImpl service = cycles();
        service.record(1L, 1000, 2000); // 第一次上报只记基准，不算流量
        service.record(1L, 1100, 2200);
        assertEquals(300, service.usedBytes(1L));

        assertTrue(service.clear(1L));
        verify(service).saveOrUpdate(org.mockito.ArgumentMatchers.argThat(saved ->
                saved.getUpBytes() == 0 && saved.getDownBytes() == 0
                        && saved.getLastRawUp() == 1100 && saved.getLastRawDown() == 2200));
        assertEquals(0, service.usedBytes(1L));

        // 基准还在：下次只计增量，不会把整个网卡计数都算进来
        NodeTrafficCycle next = service.record(1L, 1110, 2220);
        assertEquals(10, next.getUpBytes());
        assertEquals(20, next.getDownBytes());
        assertEquals(30, service.usedBytes(1L));
    }

    @Test
    void nodeThatNeverReportedHasNothingToClearOrSave() {
        NodeTrafficCycleServiceImpl service = cycles();

        assertEquals(0, service.usedBytes(2L));
        assertTrue(service.clear(2L));

        verify(service, never()).saveOrUpdate(any(NodeTrafficCycle.class));
        assertTrue(((java.util.Set<?>) ReflectionTestUtils.getField(service, "dirty")).isEmpty());
    }

    @Test
    void failedWriteLeavesTheExistingUsageInMemory() {
        NodeTrafficCycleServiceImpl service = cycles();
        service.record(1L, 1000, 2000);
        service.record(1L, 1100, 2200);
        doReturn(false).when(service).saveOrUpdate(any(NodeTrafficCycle.class));

        assertFalse(service.clear(1L));
        assertEquals(300, service.usedBytes(1L));
    }

    private DeviceGroup group(long id, long owner, Long nodeId) {
        DeviceGroup group = new DeviceGroup();
        group.setId(id);
        group.setOwnerUserId(owner);
        group.setNodeId(nodeId);
        return group;
    }

    private DeviceGroupServiceImpl groups(NodeTrafficCycleService cycle) {
        DeviceGroupServiceImpl service = spy(new DeviceGroupServiceImpl());
        ReflectionTestUtils.setField(service, "nodeTrafficCycleService", cycle);
        doReturn(group(1, 5, 11L)).when(service).getById(1L);
        doReturn(group(2, 5, 12L)).when(service).getById(2L);
        doReturn(group(3, 6, 13L)).when(service).getById(3L);
        doReturn(group(4, 5, null)).when(service).getById(4L);
        return service;
    }

    @Test
    void groupListUsesLiveUsageAndLoadsUnreportedNodesTogether() {
        var service = cycles();
        service.record(1L, 100, 200);
        var live = service.record(1L, 110, 220);
        var saved = new NodeTrafficCycle();
        saved.setNodeId(2L);
        saved.setCycleStart(live.getCycleStart());
        saved.setUpBytes(50L);
        saved.setDownBytes(25L);
        var expired = new NodeTrafficCycle();
        expired.setNodeId(3L);
        expired.setCycleStart(0L);
        expired.setUpBytes(90L);
        expired.setDownBytes(80L);
        doReturn(List.of(saved, expired)).when(service).list(any());
        assertEquals(Map.of(1L, 30L, 2L, 75L, 3L, 0L, 4L, 0L),
                service.usedBytesByNode(Set.of(1L, 2L, 3L, 4L)));
        verify(service).list(any());
        assertTrue(service.clear(1L));
        assertEquals(Map.of(1L, 0L), service.usedBytesByNode(Set.of(1L)));
    }

    @Test
    void ownerCanClearTheirDevices() {
        NodeTrafficCycleService cycle = mock(NodeTrafficCycleService.class);
        when(cycle.clear(11L)).thenReturn(true);
        when(cycle.clear(12L)).thenReturn(true);

        R result = groups(cycle).clearMyDeviceFlow(5, Arrays.asList(1L, 2L, 4L));

        assertEquals(0, result.getCode());
        verify(cycle).clear(11L);
        verify(cycle).clear(12L);
    }

    @Test
    void reportsPartialResetWhenADeviceCannotBeSaved() {
        NodeTrafficCycleService cycle = mock(NodeTrafficCycleService.class);
        when(cycle.clear(11L)).thenReturn(true);

        R result = groups(cycle).clearMyDeviceFlow(5, Arrays.asList(1L, 2L));

        assertEquals(-1, result.getCode());
        assertTrue(result.getMsg().contains("已重置 1 台设备，1 台设备重置失败"));
    }

    @Test
    void anyDeviceOfAnotherUserRejectsTheWholeRequest() {
        NodeTrafficCycleService cycle = mock(NodeTrafficCycleService.class);

        R result = groups(cycle).clearMyDeviceFlow(5, Arrays.asList(1L, 3L));

        assertEquals(-1, result.getCode());
        verify(cycle, never()).clear(any());
    }

    @Test
    void emptySelectionIsRejected() {
        NodeTrafficCycleService cycle = mock(NodeTrafficCycleService.class);
        assertEquals(-1, groups(cycle).clearMyDeviceFlow(5, Collections.emptyList()).getCode());
        assertEquals(-1, groups(cycle).clearMyDeviceFlow(5, null).getCode());
    }

    @Test
    void adminClearsSharedNodesOnceAndSkipsChains() {
        var cycle = mock(NodeTrafficCycleService.class);
        var service = groups(cycle);
        var chain = group(4, 5, null);
        chain.setDirection("chain");
        doReturn(List.of(group(1, 5, 11L), group(2, 6, 11L), chain))
                .when(service).listByIds(Set.of(1L, 2L, 4L));
        when(cycle.clear(11L)).thenReturn(true);
        assertEquals(0, service.clearDeviceGroupFlow(List.of(1L, 2L, 4L, 1L)).getCode());
        verify(cycle).clear(11L);
        org.mockito.Mockito.verifyNoMoreInteractions(cycle);
    }

    @Test
    void emptyMissingOrUnboundSelectionsDoNotClearAnything() {
        var cycle = mock(NodeTrafficCycleService.class);
        var service = groups(cycle);
        doReturn(List.of(group(1, 5, 11L))).when(service).listByIds(Set.of(1L, 9L));
        doReturn(List.of(group(4, 5, null))).when(service).listByIds(Set.of(4L));
        assertEquals(400, service.clearDeviceGroupFlow(List.of()).getCode());
        assertEquals(400, service.clearDeviceGroupFlow(Arrays.asList(1L, null)).getCode());
        assertEquals(-1, service.clearDeviceGroupFlow(List.of(1L, 9L)).getCode());
        assertEquals(-1, service.clearDeviceGroupFlow(List.of(4L)).getCode());
        verifyNoInteractions(cycle);
    }

    @Test
    void adminResetRequiresDeviceGroupPermissionAndIntegerIds() throws Exception {
        assertTrue(DeviceGroupController.class.getMethod("clearFlow", Map.class).isAnnotationPresent(RequireRole.class));
        assertTrue(MenuPermission.allowsEndpoint("deviceGroup", "/api/v1/deviceGroup/clearFlow"));
        assertFalse(MenuPermission.allowsEndpoint("singleTunnel", "/api/v1/deviceGroup/clearFlow"));
        assertFalse(MenuPermission.allowsEndpoint("forward", "/api/v1/deviceGroup/clearFlow"));
        var controller = new DeviceGroupController();
        assertEquals(400, controller.clearFlow(Map.of()).getCode());
        assertEquals(400, controller.clearFlow(Map.of("ids", List.of(1, 2.1))).getCode());
    }

    @Test
    void endpointFollowsTheSingleTunnelPagePermission() {
        assertTrue(MenuPermission.allowsEndpoint("singleTunnel", "/api/v1/userDeviceGroup/clearFlow"));
        assertFalse(MenuPermission.allowsEndpoint("forward", "/api/v1/userDeviceGroup/clearFlow"));
    }
}
