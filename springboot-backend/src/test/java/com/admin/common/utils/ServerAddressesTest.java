package com.admin.common.utils;

import com.admin.common.dto.ChainExitHop;
import com.admin.entity.Tunnel;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ServerAddressesTest {
    @Test
    void normalizeMixedHosts() {
        assertEquals("192.0.2.1,example.org,2001:db8::1", ServerAddresses.normalize(
                " 192.0.2.1\nexample.org， [2001:db8::1],192.0.2.1 "));
        assertEquals("", ServerAddresses.normalize(""));
        assertNull(ServerAddresses.normalize(null));
        for (String invalid : List.of(",,", "https://example.org", "host:8080", "999.0.0.1", "a b")) {
            assertThrows(IllegalArgumentException.class, () -> ServerAddresses.normalize(invalid));
        }
    }

    @Test
    void rotateWithinExitBeforeTryingBackups() {
        Tunnel tunnel = new Tunnel();
        tunnel.setOutIp("192.0.2.1,2001:db8::1");
        tunnel.setBackupOutIps(List.of("b.example,c.example", "last.example"));
        assertEquals(4, ServerAddresses.retries(tunnel));
        List<String> groups = new ArrayList<>();
        for (String hosts : ExitFailover.allOutIps(tunnel)) groups.add(ServerAddresses.endpoints(hosts, 2000));
        JSONObject hop = FluxNodeUtil.buildChain("test", groups, "tls", null).getJSONArray("hops").getJSONObject(0);
        assertEquals("rr", hop.getJSONObject("selector").getString("strategy"));
        JSONArray nodes = hop.getJSONArray("nodes");
        assertEquals(5, nodes.size());
        assertEquals("[2001:db8::1]:2000", nodes.getJSONObject(1).getString("addr"));
        assertFalse(nodes.getJSONObject(1).containsKey("metadata"));
        assertTrue(nodes.getJSONObject(2).getJSONObject("metadata").getBooleanValue("backup"));
        assertEquals(1, nodes.getJSONObject(3).getJSONObject("metadata").getIntValue("exitPriority"));
        assertEquals(2, nodes.getJSONObject(4).getJSONObject("metadata").getIntValue("exitPriority"));
    }

    @Test
    void intermediateHopRetriesAndProbesUseSeparateHosts() {
        List<ChainExitHop> hops = List.of(new ChainExitHop(1L, 1L, 1111, "tls", "first.example"),
                new ChainExitHop(2L, 2L, 2222, "tls", "second.example,::1"));
        JSONObject service = ChainExit.buildHopService(ChainExit.hopService("test", 0, hops, "target:80", null, null, null));
        assertEquals(1, service.getJSONObject("handler").getIntValue("retries"));
        JSONObject chain = ChainExit.buildHopChain(ChainExit.hopChain("test", 0, hops));
        assertEquals(2, chain.getJSONArray("hops").getJSONObject(0).getJSONArray("nodes").size());
        List<TcpPingDiagnosisUtil.Probe> probes = new ArrayList<>();
        TcpPingDiagnosisUtil.addServerProbes(probes, null, hops.get(1).getIp(), 2222, "test", "outbound", 1L);
        assertEquals(2, probes.size());
        assertEquals("::1", probes.get(1).targetIp);
    }
}
