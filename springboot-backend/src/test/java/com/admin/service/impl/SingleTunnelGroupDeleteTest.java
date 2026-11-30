package com.admin.service.impl;

import com.admin.entity.DeviceGroup;
import com.admin.entity.SingleTunnelGroup;
import com.admin.service.DeviceGroupService;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SingleTunnelGroupDeleteTest {

    private EmbeddedDatabase database;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private SingleTunnelGroupServiceImpl service(DeviceGroupService devices, Long ownerId) {
        SingleTunnelGroupServiceImpl service = spy(new SingleTunnelGroupServiceImpl());
        ReflectionTestUtils.setField(service, "deviceGroupService", devices);
        ReflectionTestUtils.setField(service, "transactionTemplate",
                new TransactionTemplate(new DataSourceTransactionManager(database)));
        SingleTunnelGroup group = new SingleTunnelGroup();
        group.setId(10L);
        group.setOwnerUserId(ownerId);
        doReturn(ownerId == 5L ? group : null).when(service).getOne(any(Wrapper.class));
        doReturn(true).when(service).removeById(10L);
        return service;
    }

    @Test
    @SuppressWarnings("unchecked")
    void deletingAGroupMovesOnlyTheOwnersDevicesBackToUngrouped() {
        DeviceGroupService devices = mock(DeviceGroupService.class);

        assertEquals(0, service(devices, 5L).deleteMyGroup(5, 10L).getCode());

        ArgumentCaptor<Wrapper<DeviceGroup>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(devices).update(captor.capture());
        UpdateWrapper<DeviceGroup> update = (UpdateWrapper<DeviceGroup>) captor.getValue();
        assertTrue(update.getSqlSet().contains("single_tunnel_group_id"));
        assertTrue(update.getSqlSegment().contains("owner_user_id"));
        assertTrue(update.getParamNameValuePairs().containsValue(10L));
        assertTrue(update.getParamNameValuePairs().containsValue(5));
    }

    @Test
    void otherUsersGroupCannotBeDeleted() {
        DeviceGroupService devices = mock(DeviceGroupService.class);
        SingleTunnelGroupServiceImpl service = service(devices, 6L);

        assertEquals(-1, service.deleteMyGroup(5, 10L).getCode());

        verify(devices, never()).update(any(Wrapper.class));
        verify(service, never()).removeById(10L);
    }

    @Test
    void aFailedDetachDoesNotDeleteTheGroup() {
        DeviceGroupService devices = mock(DeviceGroupService.class);
        when(devices.count(any(Wrapper.class))).thenReturn(1);
        SingleTunnelGroupServiceImpl service = service(devices, 5L);

        assertEquals(-1, service.deleteMyGroup(5, 10L).getCode());

        verify(service, never()).removeById(10L);
    }

    @Test
    void aFailedDeleteRollsBackTheDetach() {
        JdbcTemplate jdbc = new JdbcTemplate(database);
        jdbc.execute("CREATE TABLE device (group_id BIGINT)");
        jdbc.update("INSERT INTO device VALUES (10)");
        DeviceGroupService devices = mock(DeviceGroupService.class);
        when(devices.update(any(Wrapper.class))).thenAnswer(call -> jdbc.update("UPDATE device SET group_id = NULL") == 1);
        SingleTunnelGroupServiceImpl service = service(devices, 5L);
        doReturn(false).when(service).removeById(10L);

        assertEquals(-1, service.deleteMyGroup(5, 10L).getCode());

        assertEquals(10L, jdbc.queryForObject("SELECT group_id FROM device", Long.class));
    }
}
