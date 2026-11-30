package com.admin.service.impl;

import com.admin.common.dto.NodeUpdateDto;
import com.admin.common.utils.NodeGroupScope;
import com.admin.entity.Node;
import com.admin.entity.NodeGroup;
import com.admin.entity.NodeGroupRelation;
import com.admin.mapper.NodeGroupRelationMapper;
import com.admin.service.ForwardService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NodeGroupScopeChangeTest {
    @Test
    void movingAnExistingNodeQueuesAScopeRecheck() {
        var service = spy(new NodeServiceImpl());
        var memberships = mock(NodeGroupRelationMapper.class);
        var forwards = mock(ForwardService.class);
        ReflectionTestUtils.setField(service, "nodeGroupRelationMapper", memberships);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        var node = new Node();
        node.setId(15L);
        node.setIp("192.0.2.1");
        node.setServerIp("192.0.2.1");
        node.setPortSta(15000);
        node.setPortEnd(16000);
        node.setStatus(1);
        doReturn(node).when(service).getOne(any());
        doReturn(true).when(service).updateById(any(Node.class));
        var previous = new NodeGroupRelation();
        previous.setNodeGroupId(30L);
        when(memberships.selectList(any())).thenReturn(List.of(previous));

        var update = new NodeUpdateDto();
        update.setId(node.getId());
        update.setIp(node.getIp());
        update.setServerIp(node.getServerIp());
        update.setPortSta(node.getPortSta());
        update.setPortEnd(node.getPortEnd());
        update.setNodeGroupIds(List.of(30L));
        assertEquals(0, service.updateNode(update).getCode());
        verifyNoInteractions(forwards);

        update.setNodeGroupIds(List.of(31L));
        assertEquals(0, service.updateNode(update).getCode());
        verify(forwards).queueNodeScopeSync(15L, null);
    }

    @Test
    void deletingANodeGroupRechecksUserGroupsThatReferenceIt() {
        var service = spy(new NodeGroupServiceImpl());
        var memberships = mock(NodeGroupRelationMapper.class);
        var scope = mock(NodeGroupScope.class);
        var forwards = mock(ForwardService.class);
        ReflectionTestUtils.setField(service, "nodeGroupRelationMapper", memberships);
        ReflectionTestUtils.setField(service, "nodeGroupScope", scope);
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        doReturn(new NodeGroup()).when(service).getById(30L);
        doReturn(true).when(service).removeById(30L);
        when(scope.userGroupsUsing(List.of(30L))).thenReturn(List.of(17L));

        assertEquals(0, service.deleteNodeGroup(30L).getCode());
        verify(memberships).delete(any());
        verify(forwards).queueUserGroupScopeSync(17L, null);
    }
}
