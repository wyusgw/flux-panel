package com.admin.common.utils;

import com.admin.common.lang.R;
import com.admin.entity.Node;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NodeProbeViewTest {
    @Test
    void nodesExposeStatusWithoutAddressesOrLegacyIpFields() {
        Node node = new Node();
        node.setId(42L);
        node.setServerIp("192.0.2.2");
        node.setDetectedIp("192.0.2.3");
        node.setIp("192.0.2.4");
        node.setPublicIps("1.1.1.1,2606:4700:4700::1111");
        assertFalse(new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(node).has("publicIps"));
        assertFalse(JSONObject.toJSONString(node).contains("publicIps"));
        node.setRetainedInfo("""
                {"ip":"192.0.2.5","ipv6":"2001:db8::1","cpu_usage":24,"cycle_upload":100}
                """);
        var response = NodeProbeView.nodes(R.ok(List.of(node)));
        var summary = (NodeProbeView.Summary) ((List<?>) response.getData()).get(0);
        assertEquals(42L, summary.id());
        assertEquals(Map.of("cpu_usage", 24, "cycle_upload", 100), JSONObject.parseObject(summary.retainedInfo()));
        assertEquals("192.0.2.2", node.getServerIp());
    }

    @Test
    void groupSummaryOmitsNestedNodeAndPreservesVisibilityFields() {
        var group = Map.of("nodeId", 7, "hideInProbe", 1, "node", Map.of("ip", "192.0.2.1"));
        var response = NodeProbeView.groups(R.ok(List.of(group)));
        assertEquals(List.of(Map.of("nodeId", 7, "hideInProbe", 1)), response.getData());
        var denied = R.err("denied");
        assertSame(denied, NodeProbeView.groups(denied));
        assertSame(denied, NodeProbeView.nodes(denied));
    }
}
