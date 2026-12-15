package com.admin.service.impl;

import com.admin.common.dto.UserDeviceGroupDto;
import com.admin.common.dto.UserDeviceGroupUpdateDto;
import com.admin.common.lang.R;
import com.admin.entity.DeviceGroup;
import com.admin.entity.Node;
import com.admin.entity.ViteConfig;
import com.admin.service.ForwardService;
import com.admin.service.NodeService;
import com.admin.service.TaskQueueService;
import com.admin.service.ViteConfigService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserDevicePolicyTest {
    private final DeviceGroupServiceImpl service = spy(new DeviceGroupServiceImpl());
    private final ForwardService forwards = mock(ForwardService.class);

    @Test
    void createDefaultsToOptionalAndPersistsExplicitZero() {
        var config = mock(ViteConfigService.class);
        var enabled = new ViteConfig();
        enabled.setValue("true");
        when(config.getOne(any())).thenReturn(enabled);
        ReflectionTestUtils.setField(service, "viteConfigService", config);
        var nodes = mock(NodeService.class);
        when(nodes.createNode(any())).thenReturn(R.ok(new Node()));
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        doReturn(true).when(service).save(any(DeviceGroup.class));
        var dto = new UserDeviceGroupDto();
        dto.setDirection("inbound");
        assertEquals(1, ((DeviceGroup) service.createUserDeviceGroup(1, dto).getData()).getDirectForwardMode());
        dto.setDirectForwardMode(0);
        var group = (DeviceGroup) service.createUserDeviceGroup(1, dto).getData();
        assertEquals(0, group.getDirectForwardMode());
        doReturn(List.of(group)).when(service).list(any());
        var result = (List<?>) service.listMyDeviceGroups(1).getData();
        assertEquals(0, ((Map<?, ?>) result.get(0)).get("directForwardMode"));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void entryUpdatesQueueSyncIncludingReturnToOptional(int mode) {
        var group = device("inbound");
        group.setDirectForwardMode(mode == 1 ? 2 : 1);
        assertEquals(0, service.updateUserDeviceGroup(1, update(mode)).getCode());
        assertEquals(mode, group.getDirectForwardMode());
        verify(forwards).queueIngressPolicySync(7L, null, mode, true, null);
    }

    @Test
    void returningToOptionalCancelsPendingPolicySync() {
        var group = device("inbound");
        group.setDirectForwardMode(2);
        var queue = mock(TaskQueueService.class);
        var sync = new ForwardServiceImpl();
        ReflectionTestUtils.setField(sync, "taskQueueService", queue);
        ReflectionTestUtils.setField(service, "forwardService", sync);
        assertEquals(0, service.updateUserDeviceGroup(1, update(1)).getCode());
        verify(queue).removeByTypeAndKey("FORWARD_SYNC", "ingress-policy:7");
    }

    @Test
    void invalidMissingAndExitModesCannotOverwritePolicy() {
        var group = device("inbound");
        group.setDirectForwardMode(2);
        assertNotEquals(0, service.updateUserDeviceGroup(1, update(3)).getCode());
        assertEquals(0, service.updateUserDeviceGroup(1, update(null)).getCode());
        assertEquals(2, group.getDirectForwardMode());
        group.setDirection("outbound");
        group.setDirectForwardMode(1);
        assertEquals(0, service.updateUserDeviceGroup(1, update(0)).getCode());
        assertEquals(1, group.getDirectForwardMode());
        verifyNoInteractions(forwards);
    }

    private DeviceGroup device(String direction) {
        var group = new DeviceGroup();
        group.setId(7L);
        group.setOwnerUserId(1L);
        group.setDirection(direction);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        doReturn(group).when(service).getOne(any());
        doReturn(true).when(service).updateById(any(DeviceGroup.class));
        return group;
    }

    private UserDeviceGroupUpdateDto update(Integer mode) {
        var dto = new UserDeviceGroupUpdateDto();
        dto.setId(7L);
        dto.setDirectForwardMode(mode);
        return dto;
    }
}
