package com.admin.service.impl;

import com.admin.common.dto.TunnelDto;
import com.admin.common.dto.TunnelUpdateDto;
import com.admin.common.utils.FluxNodeUtil;
import com.admin.common.lang.R;
import com.admin.entity.Forward;
import java.util.function.Supplier;
import com.admin.entity.Node;
import com.admin.entity.Tunnel;
import com.admin.service.FlowBillingHistory;
import com.admin.service.ForwardService;
import com.admin.service.NodeService;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
        dto.setTcpListenAddr("::");
        dto.setUdpListenAddr(" [::1] ");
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
        assertEquals("[::]", saved.getValue().getTcpListenAddr());
        assertEquals("[::1]", saved.getValue().getUdpListenAddr());
    }

    @Test
    void rejectsListenPortInHostFieldAndStoresNormalizedIpv6OnUpdate() {
        TunnelServiceImpl service = spy(new TunnelServiceImpl());
        Tunnel existing = new Tunnel();
        existing.setId(1L);
        existing.setTcpListenAddr("0.0.0.0");
        existing.setUdpListenAddr("0.0.0.0");
        doReturn(existing, (Tunnel) null).when(service).getOne(any());
        doReturn(true).when(service).updateById(any(Tunnel.class));
        ReflectionTestUtils.setField(service, "flowBillingHistory", mock(FlowBillingHistory.class));
        ForwardService forwards = mock(ForwardService.class);
        when(forwards.runTunnelUpdate(any())).thenAnswer(call -> call.<Supplier<R>>getArgument(0).get());
        when(forwards.list(any())).thenReturn(List.of());
        ReflectionTestUtils.setField(service, "forwardService", forwards);
        TunnelUpdateDto dto = new TunnelUpdateDto();
        dto.setId(1L);
        dto.setName("test");
        dto.setProtocol("tls");
        dto.setFlow(1);
        dto.setTcpListenAddr("[::1]:8000");
        dto.setUdpListenAddr("::");

        assertNotEquals(0, service.updateTunnel(dto).getCode());
        verify(service, never()).updateById(any(Tunnel.class));

        doReturn(existing, (Tunnel) null).when(service).getOne(any());
        dto.setTcpListenAddr("::1");
        assertEquals(0, service.updateTunnel(dto).getCode());
        assertEquals("[::1]", existing.getTcpListenAddr());
        assertEquals("[::]", existing.getUdpListenAddr());
    }

    @ParameterizedTest
    @CsvSource({"1,2,3", "2,1,2"})
    void editingRouteUpdatesBothEndpointsAndSchedulesExistingForward(int oldType, int newType, long expectedExit) {
        TunnelServiceImpl service = spy(new TunnelServiceImpl());
        service.nodeService = mock(NodeService.class);
        service.flowBillingHistory = mock(FlowBillingHistory.class);
        ForwardService forwards = mock(ForwardService.class);
        service.forwardService = forwards;
        when(forwards.runTunnelUpdate(any())).thenAnswer(call -> call.<Supplier<R>>getArgument(0).get());

        Tunnel tunnel = new Tunnel();
        tunnel.setId(7L);
        tunnel.setType(oldType);
        tunnel.setInNodeId(1L);
        tunnel.setOutNodeId(oldType == 1 ? 1L : 3L);
        doReturn(tunnel, (Tunnel) null).when(service).getOne(any());
        doReturn(true).when(service).updateById(any(Tunnel.class));
        Node entry = new Node();
        entry.setIp("192.0.2.1");
        entry.setServerIp("192.0.2.2");
        Node exit = new Node();
        exit.setServerIp("192.0.2.3");
        when(service.nodeService.getById(2L)).thenReturn(entry);
        when(service.nodeService.getById(3L)).thenReturn(exit);
        Forward rule = new Forward();
        rule.setId(9L);
        rule.setTunnelId(7);
        when(forwards.list(any())).thenReturn(List.of(rule));
        when(forwards.migrateTunnelForward(eq(rule), any(), eq(tunnel))).thenReturn(R.ok());

        TunnelUpdateDto dto = new TunnelUpdateDto();
        dto.setId(7L);
        dto.setType(newType);
        dto.setFlow(1);
        dto.setInNodeId(2L);
        dto.setOutNodeId(newType == 2 ? 3L : null);
        dto.setProtocol("tls");
        dto.setTcpListenAddr("::");
        dto.setUdpListenAddr("::");
        assertEquals(0, service.updateTunnel(dto).getCode());
        assertEquals(newType, tunnel.getType());
        assertEquals(2L, tunnel.getInNodeId());
        assertEquals(expectedExit, tunnel.getOutNodeId());
        assertEquals(entry.getIp(), tunnel.getInIp());
        assertEquals(newType == 1 ? entry.getServerIp() : exit.getServerIp(), tunnel.getOutIp());
        ArgumentCaptor<Tunnel> previous = ArgumentCaptor.forClass(Tunnel.class);
        verify(forwards).migrateTunnelForward(eq(rule), previous.capture(), eq(tunnel));
        assertEquals(1L, previous.getValue().getInNodeId());
        verify(service.flowBillingHistory).recordRouteChange(9L,
                FlowBillingHistory.Route.of(rule, previous.getValue()), FlowBillingHistory.Route.of(rule, tunnel), tunnel.getUpdatedTime());
        verify(forwards).queueTunnelForwardSync(rule, tunnel);
    }

    @ParameterizedTest
    @CsvSource({"0,false", "0.04,false", "0.1,true", "1.20,true", "1.25,false", "100,true", "100.1,false"})
    void createAndUpdateAcceptOnlyRepresentablePositiveRatios(String value, boolean valid) {
        try (var factory = javax.validation.Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            var ratio = new java.math.BigDecimal(value);
            TunnelDto create = new TunnelDto();
            create.setTrafficRatio(ratio);
            TunnelUpdateDto update = new TunnelUpdateDto();
            update.setTrafficRatio(ratio);
            assertEquals(valid, validator.validateProperty(create, "trafficRatio").isEmpty());
            assertEquals(valid, validator.validateProperty(update, "trafficRatio").isEmpty());
        }
    }

    @Test
    void existingUnbracketedIpv6IsNormalizedWhenPushedToEitherListener() {
        assertEquals("0.0.0.0", FluxNodeUtil.normalizeListenHost("[0.0.0.0]"));
        Tunnel tunnel = new Tunnel();
        tunnel.setTcpListenAddr("::");
        tunnel.setUdpListenAddr("fe80::1%eth0");
        for (String protocol : List.of("tcp", "udp")) {
            JSONObject service = ReflectionTestUtils.invokeMethod(FluxNodeUtil.class, "createServiceConfig",
                    "test", 8000, null, "192.0.2.3:9000", protocol, 1, tunnel, null, null, null, null, null, null);
            assertEquals("tcp".equals(protocol) ? "[::]:8000" : "[fe80::1%eth0]:8000", service.getString("addr"));
        }
    }
}
