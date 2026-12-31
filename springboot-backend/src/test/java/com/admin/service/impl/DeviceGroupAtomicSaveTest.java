package com.admin.service.impl;

import com.admin.common.dto.DeviceGroupDto;
import com.admin.common.dto.DeviceGroupUpdateDto;
import com.admin.common.dto.NodeDto;
import com.admin.common.lang.R;
import com.admin.entity.Node;
import com.admin.entity.NodeGroup;
import com.admin.entity.NodeGroupRelation;
import com.admin.mapper.NodeGroupMapper;
import com.admin.mapper.NodeGroupRelationMapper;
import org.mockito.ArgumentCaptor;
import com.admin.entity.DeviceGroup;
import com.admin.entity.DeviceGroupChainHop;
import com.admin.entity.DeviceGroupUserGroupRelation;
import com.admin.mapper.DeviceGroupChainHopMapper;
import com.admin.mapper.DeviceGroupMapper;
import com.admin.mapper.DeviceGroupUserGroupRelationMapper;
import com.admin.service.DeviceGroupService;
import com.admin.service.FlowBillingHistory;
import com.admin.service.NodeService;
import com.admin.service.ForwardService;
import com.admin.service.TunnelService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

class DeviceGroupAtomicSaveTest {

    @ParameterizedTest
    @ValueSource(strings = {"omit", "clear", "assign"})
    void jointSaveOnlyChangesMembershipsWhenRequested(String mode) {
        var service = spy(new DeviceGroupServiceImpl());
        var nodes = mock(NodeService.class);
        var groups = mock(NodeGroupMapper.class);
        var relations = mock(NodeGroupRelationMapper.class);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        ReflectionTestUtils.setField(service, "nodeGroupMapper", groups);
        ReflectionTestUtils.setField(service, "nodeGroupRelationMapper", relations);
        ReflectionTestUtils.setField(service, "userGroupRelationMapper", mock(DeviceGroupUserGroupRelationMapper.class));
        var node = new Node();
        node.setId(21L);
        when(nodes.createNode(any())).thenReturn(R.ok(node));
        when(nodes.getById(21L)).thenReturn(node);
        when(groups.selectList(any())).thenReturn(List.of(new NodeGroup(), new NodeGroup()));
        doReturn(true).when(service).save(any(DeviceGroup.class));

        var dto = new DeviceGroupDto();
        dto.setDirection("monitor");
        dto.setNode(new NodeDto());
        dto.setHideInProbe(0);
        if ("clear".equals(mode)) dto.setNodeGroupIds(List.of());
        if ("assign".equals(mode)) dto.setNodeGroupIds(List.of(3L, 4L, 3L));

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertEquals(0, service.createDeviceGroup(dto).getCode());
            verify(relations, times("omit".equals(mode) ? 0 : 1)).delete(any());
            var rows = ArgumentCaptor.forClass(NodeGroupRelation.class);
            verify(relations, times("assign".equals(mode) ? 2 : 0)).insert(rows.capture());
            if ("assign".equals(mode)) {
                assertEquals(List.of(3L, 4L), rows.getAllValues().stream().map(NodeGroupRelation::getNodeGroupId).toList());
                rows.getAllValues().forEach(row -> assertEquals(21L, row.getNodeId()));
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refreshesOpenProbesWhenTheVisibleUserGroupsChange(boolean changed) {
        var service = spy(new DeviceGroupServiceImpl());
        var group = new DeviceGroup();
        group.setId(7L);
        group.setDirection("inbound");
        group.setNodeId(10L);
        group.setHideInProbe(0);
        group.setDirectForwardMode(1);
        doReturn(group).when(service).getOne(any());
        ReflectionTestUtils.setField(service, "forwardService", mock(ForwardService.class));
        var nodes = mock(NodeService.class);
        var node = new Node();
        node.setServerIp("192.0.2.1");
        when(nodes.getById(10L)).thenReturn(node);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        ReflectionTestUtils.setField(service, "chainHopMapper", mock(DeviceGroupChainHopMapper.class));
        var relations = mock(DeviceGroupUserGroupRelationMapper.class);
        var previous = new DeviceGroupUserGroupRelation();
        previous.setDeviceGroupId(7L);
        previous.setUserGroupId(42L);
        when(relations.selectList(any())).thenReturn(List.of(previous));
        ReflectionTestUtils.setField(service, "userGroupRelationMapper", relations);
        ReflectionTestUtils.setField(service, "flowBillingHistory", mock(FlowBillingHistory.class));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), DeviceGroup.class);
        doReturn(true).when(service).update(any(DeviceGroup.class), any(Wrapper.class));

        var update = new DeviceGroupUpdateDto();
        update.setId(7L);
        update.setNodeId(10L);
        update.setDirection("inbound");
        update.setUserGroupIds(List.of(changed ? 43L : 42L));

        TransactionSynchronizationManager.initSynchronization();
        try {
            assertEquals(0, service.updateDeviceGroup(update).getCode());
            verify(relations).insert(any(DeviceGroupUserGroupRelation.class));
            assertEquals(changed ? 1 : 0, TransactionSynchronizationManager.getSynchronizations().size());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aGroupInUseCannotChangeItsBoundNode() {
        DeviceGroupServiceImpl service = spy(new DeviceGroupServiceImpl());
        DeviceGroup group = new DeviceGroup();
        group.setId(7L);
        group.setDirection("inbound");
        group.setNodeId(10L);
        doReturn(group).when(service).getOne(any());
        ForwardService forwards = mock(ForwardService.class);
        when(forwards.count(any())).thenReturn(1);
        ReflectionTestUtils.setField(service, "forwardService", forwards);

        DeviceGroupUpdateDto update = new DeviceGroupUpdateDto();
        update.setId(7L);
        update.setDirection("inbound");
        update.setNodeId(11L);

        R result = service.updateDeviceGroup(update);
        assertNotEquals(0, result.getCode());
        assertEquals(10L, group.getNodeId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aGroupUsedThroughAChainOrBackupCannotChangeItsBoundNode(boolean chain) {
        DeviceGroupServiceImpl service = spy(new DeviceGroupServiceImpl());
        DeviceGroup group = new DeviceGroup();
        group.setId(7L);
        group.setDirection("outbound");
        group.setNodeId(10L);
        doReturn(group).when(service).getOne(any());
        ForwardService forwards = mock(ForwardService.class);
        when(forwards.count(any())).thenReturn(0, 1);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        DeviceGroupChainHopMapper hops = mock(DeviceGroupChainHopMapper.class);
        ReflectionTestUtils.setField(service, "chainHopMapper", hops);
        if (chain) {
            DeviceGroupChainHop hop = new DeviceGroupChainHop();
            hop.setDeviceGroupId(20L);
            when(hops.selectList(any())).thenReturn(java.util.List.of(hop));
            doReturn(java.util.List.of()).when(service).list(any());
        } else {
            DeviceGroup firstParent = new DeviceGroup();
            firstParent.setId(20L);
            DeviceGroup secondParent = new DeviceGroup();
            secondParent.setId(21L);
            doReturn(java.util.List.of(firstParent), java.util.List.of(secondParent), java.util.List.of())
                    .when(service).list(any());
        }

        DeviceGroupUpdateDto update = new DeviceGroupUpdateDto();
        update.setId(7L);
        update.setDirection("outbound");
        update.setNodeId(11L);

        assertNotEquals(0, service.updateDeviceGroup(update).getCode());
        assertEquals(10L, group.getNodeId());
    }

    @ParameterizedTest
    @CsvSource({"inbound,1,2", "inbound,2,2", "both,2,1", "both,0,1"})
    void savingAnEntryPolicySyncsPureEntriesAndCancelsOldPoliciesForDualRoleGroups(
            String direction, int previousMode, int expectedMode) {
        var service = spy(new DeviceGroupServiceImpl());
        var group = new DeviceGroup();
        group.setId(7L);
        group.setDirection("inbound");
        group.setNodeId(10L);
        group.setHideInProbe(0);
        group.setDirectForwardMode(previousMode);
        doReturn(group).when(service).getOne(any());
        var forwards = mock(ForwardService.class);
        when(forwards.queueIngressPolicySync(7L, 10L, 2, previousMode != 2, null)).thenReturn(true);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        var nodes = mock(NodeService.class);
        var node = new Node();
        node.setServerIp("192.0.2.1");
        when(nodes.getById(10L)).thenReturn(node);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        ReflectionTestUtils.setField(service, "chainHopMapper", mock(DeviceGroupChainHopMapper.class));
        ReflectionTestUtils.setField(service, "userGroupRelationMapper", mock(DeviceGroupUserGroupRelationMapper.class));
        ReflectionTestUtils.setField(service, "flowBillingHistory", mock(FlowBillingHistory.class));
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), DeviceGroup.class);
        doReturn(true).when(service).update(any(DeviceGroup.class), any(Wrapper.class));

        var update = new DeviceGroupUpdateDto();
        update.setId(7L);
        update.setNodeId(10L);
        update.setDirection(direction);
        update.setDirectForwardMode(2);

        R result = service.updateDeviceGroup(update);

        assertEquals(0, result.getCode());
        assertEquals(expectedMode, group.getDirectForwardMode());
        if (expectedMode == 2) assertEquals("设备组已保存，正在同步既有转发规则", result.getMsg());
        verify(forwards).queueIngressPolicySync(7L, 10L, expectedMode, previousMode != expectedMode, null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void switchingToMonitorAllowsAutomaticAddressOnSharedNodes(boolean shared) {
        var database = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE saved_group (id bigint PRIMARY KEY, direction varchar(12))");
            jdbc.execute("INSERT INTO saved_group VALUES (7, 'inbound')");
            if (shared) {
                jdbc.execute("INSERT INTO saved_group VALUES (8, 'outbound')");
            }
            var transaction = new DataSourceTransactionManager(database);
            var groups = spy(new DeviceGroupServiceImpl());
            var nodes = spy(new NodeServiceImpl());
            var node = new Node();
            node.setId(10L);
            node.setIp("192.0.2.1");
            node.setServerIp("192.0.2.1");
            var groupMapper = mock(DeviceGroupMapper.class);
            when(groupMapper.selectList(any())).thenAnswer(call -> jdbc.query("SELECT * FROM saved_group", (rs, row) -> {
                var group = new DeviceGroup();
                group.setId(rs.getLong("id"));
                group.setDirection(rs.getString("direction"));
                group.setNodeId(10L);
                return group;
            }));
            ReflectionTestUtils.setField(nodes, "deviceGroupMapper", groupMapper);
            ReflectionTestUtils.setField(nodes, "forwardService", mock(ForwardService.class));
            ReflectionTestUtils.setField(nodes, "tunnelService", mock(TunnelService.class));
            doReturn(node).when(nodes).getOne(any());
            doReturn(node).when(nodes).getById(10L);
            doAnswer(call -> {
                Node updated = call.getArgument(0);
                assertEquals("", updated.getIp());
                assertEquals("", updated.getServerIp());
                return true;
            }).when(nodes).updateById(any(Node.class));

            ProxyFactory nodeProxy = new ProxyFactory(nodes);
            nodeProxy.addAdvice(new TransactionInterceptor(transaction, new AnnotationTransactionAttributeSource()));
            ReflectionTestUtils.setField(groups, "nodeService", nodeProxy.getProxy());
            ReflectionTestUtils.setField(groups, "forwardService", mock(ForwardService.class));
            ReflectionTestUtils.setField(groups, "chainHopMapper", mock(DeviceGroupChainHopMapper.class));
            ReflectionTestUtils.setField(groups, "userGroupRelationMapper", mock(DeviceGroupUserGroupRelationMapper.class));
            ReflectionTestUtils.setField(groups, "flowBillingHistory", mock(FlowBillingHistory.class));
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), DeviceGroup.class);
            var inbound = new DeviceGroup();
            inbound.setId(7L);
            inbound.setNodeId(10L);
            inbound.setDirection("inbound");
            doReturn(inbound).when(groups).getOne(any());
            doReturn(0).when(groups).count(any());
            doAnswer(call -> {
                DeviceGroup updated = call.getArgument(0);
                return jdbc.update("UPDATE saved_group SET direction = ? WHERE id = ?", updated.getDirection(), updated.getId()) == 1;
            }).when(groups).update(any(DeviceGroup.class), any(Wrapper.class));
            ProxyFactory groupProxy = new ProxyFactory(groups);
            groupProxy.addAdvice(new TransactionInterceptor(transaction, new AnnotationTransactionAttributeSource()));
            DeviceGroupService service = (DeviceGroupService) groupProxy.getProxy();

            var dto = new DeviceGroupUpdateDto();
            dto.setId(7L);
            dto.setNodeId(10L);
            dto.setDirection("monitor");
            var settings = new NodeDto();
            settings.setIp("");
            settings.setServerIp("");
            settings.setPortSta(15000);
            settings.setPortEnd(16000);
            dto.setNode(settings);

            R result = service.updateDeviceGroup(dto);
            assertEquals(0, result.getCode());
            assertEquals("monitor", jdbc.queryForObject("SELECT direction FROM saved_group WHERE id = 7", String.class));
        } finally {
            database.shutdown();
        }
    }

    @Test
    void invalidGroupRollsBackTheNodeCreatedInTheSameRequest() {
        var database = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        try {
            JdbcTemplate jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE saved_node (id bigint PRIMARY KEY)");
            NodeService nodes = mock(NodeService.class);
            when(nodes.createNode(any())).thenAnswer(invocation -> {
                jdbc.update("INSERT INTO saved_node (id) VALUES (1)");
                Node node = new Node();
                node.setId(1L);
                return R.ok(node);
            });
            DeviceGroupServiceImpl target = new DeviceGroupServiceImpl();
            ReflectionTestUtils.setField(target, "nodeService", nodes);
            ProxyFactory proxy = new ProxyFactory(target);
            proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(database),
                    new AnnotationTransactionAttributeSource()));
            DeviceGroupService service = (DeviceGroupService) proxy.getProxy();

            DeviceGroupDto group = new DeviceGroupDto();
            group.setDirection("inbound");
            group.setAllowedOutGroupIds("invalid");
            NodeDto node = new NodeDto();
            node.setServerIp("198.51.100.1");
            group.setNode(node);

            assertNotEquals(0, service.createDeviceGroup(group).getCode());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM saved_node", Integer.class));
        } finally {
            database.shutdown();
        }
    }
}
