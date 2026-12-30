package com.admin.common.utils;

import com.admin.entity.Node;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeRegionLookupTest {

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Node node(String reported) {
        Node node = new Node();
        node.setId(1L);
        node.setPublicIps(reported);
        return node;
    }

    private NodeRegionLookup lookup(Map<String, String> countries, AtomicInteger calls) {
        NodeRegionLookup lookup = new NodeRegionLookup();
        lookup.countryFetcher = address -> {
            calls.incrementAndGet();
            return countries.get(address);
        };
        return lookup;
    }

    @Test
    void missingReportsNeverUseProxyOrLegacyServerAddresses() {
        Node node = node(null);
        node.setServerIp("8.8.8.8");
        node.setDetectedIp("1.1.1.1");
        node.setIp("  ");
        AtomicInteger calls = new AtomicInteger();
        NodeRegionLookup lookup = lookup(Map.of(), calls);
        assertNull(lookup.regionsOf(node).get("v4"));
        assertNull(lookup.regionsOf(node).get("v6"));
        node.setPublicIps("node.example.com,127.0.0.1,::1");
        assertNull(lookup.regionsOf(node).get("v4"));
        assertEquals(0, calls.get());
        node.setIp("9.9.9.9");
        node.setPublicIps("1.0.0.1");
        assertEquals("8.8.8.8", node.serverAddress());
        assertEquals("9.9.9.9", node.entryAddress());
    }

    @Test
    void configuredAddressesOverrideReportsUntilCleared() {
        Node node = node("1.1.1.1,2606:4700:4700::1111");
        AtomicInteger calls = new AtomicInteger();
        NodeRegionLookup lookup = lookup(Map.of("8.8.8.8", "US", "1.1.1.1", "AU",
                ip("2606:4700:4700::1111").getHostAddress(), "CA",
                ip("2400:cb00::1").getHostAddress(), "JP"), calls);
        node.setIp("10.0.0.1,8.8.8.8,1.1.1.1");
        assertEquals("us", lookup.regionsOf(node).get("v4"));
        assertNull(lookup.regionsOf(node).get("v6"));
        node.setIp("8.8.8.8\n[2400:cb00::1]");
        assertEquals(Map.of("v4", "us", "v6", "jp"), lookup.regionsOf(node));
        node.setIp("   ");
        assertEquals(Map.of("v4", "au", "v6", "ca"), lookup.regionsOf(node));
        assertEquals(4, calls.get());
    }

    @Test
    void resolvesConfiguredDomainAndCachesBothFamiliesWithoutAReport() {
        Node node = node(null);
        node.setIp("node.example.com");
        AtomicInteger resolutions = new AtomicInteger();
        NodeRegionLookup lookup = lookup(Map.of("8.8.8.8", "US",
                ip("2400:cb00::1").getHostAddress(), "JP"), new AtomicInteger());
        lookup.resolver = host -> {
            assertEquals("node.example.com", host);
            resolutions.incrementAndGet();
            return List.of(ip("192.168.1.1"), ip("8.8.8.8"), ip("2400:cb00::1"));
        };
        assertEquals(Map.of("v4", "us", "v6", "jp"), lookup.regionsOf(node));
        lookup.regionsOf(node);
        assertEquals(1, resolutions.get());
    }

    @Test
    void validatesEachFamilyIndependently() {
        String v6 = "2606:4700:4700::1111";
        assertEquals(v6, NodeRegionLookup.publicIps("10.0.0.1", v6));
        assertEquals("8.8.8.8", NodeRegionLookup.publicIps("8.8.8.8", "fd00::1"));
        assertEquals("", NodeRegionLookup.publicIps("node.example.com", "::ffff:1.1.1.1"));
        assertEquals("", NodeRegionLookup.publicIps(v6, "1.1.1.1"));
        assertEquals("", NodeRegionLookup.publicIps(null, null));
    }

    @Test
    void onlyPublicAddressesAreLookedUp() {
        for (String privateIp : new String[]{"10.0.0.1", "192.168.1.1", "172.16.0.1", "127.0.0.1", "100.64.0.1", "169.254.1.1", "fd00::1", "fe80::1", "::1"}) {
            assertFalse(NodeRegionLookup.isPublic(ip(privateIp)), privateIp);
        }
        assertTrue(NodeRegionLookup.isPublic(ip("8.8.8.8")));
        assertTrue(NodeRegionLookup.isPublic(ip("2606:4700::1111")));
    }

    @Test
    void ipv4AndIpv6RegionsComeFromTheFirstPublicAddressOfEachFamily() {
        Map<String, String> countries = new HashMap<>();
        countries.put("203.0.113.9", "US");
        // 查询时用的是 Java 写出的完整形式（2400:cb00:0:0:0:0:0:1），查询服务同样接受
        countries.put(ip("2400:cb00::1").getHostAddress(), "JP");
        AtomicInteger calls = new AtomicInteger();
        NodeRegionLookup lookup = lookup(countries, calls);
        Node node = node(NodeRegionLookup.publicIps("203.0.113.9", "2400:cb00::1"));
        assertEquals(Map.of("v4", "us", "v6", "jp"), lookup.regionsOf(node));
        node.setPublicIps("2400:cb00::1");
        node.setDetectedIp("8.8.8.8");
        assertNull(lookup.regionsOf(node).get("v4"));
        assertEquals("jp", lookup.regionsOf(node).get("v6"));
        assertEquals(2, calls.get());
    }

    @Test
    void missingFamiliesAndFailedLookupsAreEmpty() {
        AtomicInteger calls = new AtomicInteger();
        NodeRegionLookup lookup = lookup(Map.of(), calls);
        Map<String, String> regions = lookup.regionsOf(node("198.51.100.7"));
        assertNull(regions.get("v4"));
        assertNull(regions.get("v6"));
        // 查询失败也会缓存一段时间，不会每次打开页面都去查
        lookup.regionsOf(node("198.51.100.7"));
        assertEquals(1, calls.get());
    }

    @Test
    void batchReturnsEveryNode() {
        Map<String, String> countries = new HashMap<>();
        countries.put("203.0.113.9", "de");
        NodeRegionLookup lookup = lookup(countries, new AtomicInteger());
        Node a = node("203.0.113.9");
        Node b = node(null);
        b.setId(2L);
        Map<Long, Map<String, String>> result = lookup.regionsOf(Arrays.asList(a, b));
        assertEquals("de", result.get(1L).get("v4"));
        assertNull(result.get(2L).get("v4"));
    }
}
