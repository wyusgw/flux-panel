package com.admin.service.impl;

import com.admin.common.dto.TunnelDto;
import com.admin.entity.Node;
import com.admin.entity.Tunnel;
import com.admin.service.NodeService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OfflineTunnelCreationTest {
    @ParameterizedTest
    @CsvSource({"1,0,0", "2,0,1", "2,1,0", "2,0,0"})
    void savesConfiguredEndpointsEvenWhenOffline(int type, int entryStatus, int exitStatus) {
        TunnelServiceImpl service = spy(new TunnelServiceImpl());
        service.nodeService = mock(NodeService.class);
        doReturn(null).when(service).getOne(any());
        doReturn(true).when(service).save(any(Tunnel.class));

        Node entry = new Node();
        entry.setStatus(entryStatus);
        entry.setIp("192.0.2.1");
        entry.setServerIp("192.0.2.2");
        when(service.nodeService.getById(1L)).thenReturn(entry);

        TunnelDto dto = new TunnelDto();
        dto.setName("test");
        dto.setFlow(1);
        dto.setType(type);
        dto.setInNodeId(1L);
        if (type == 2) {
            Node exit = new Node();
            exit.setStatus(exitStatus);
            exit.setServerIp("192.0.2.3");
            when(service.nodeService.getById(2L)).thenReturn(exit);
            dto.setOutNodeId(2L);
            dto.setProtocol("tls");
        }

        assertEquals(0, service.createTunnel(dto).getCode());
        ArgumentCaptor<Tunnel> saved = ArgumentCaptor.forClass(Tunnel.class);
        verify(service).save(saved.capture());
        assertEquals(1L, saved.getValue().getInNodeId());
        assertEquals(type == 1 ? 1L : 2L, saved.getValue().getOutNodeId());
        assertEquals(entry.getIp(), saved.getValue().getInIp());
        assertEquals(type == 1 ? entry.getServerIp() : "192.0.2.3", saved.getValue().getOutIp());
    }
}
