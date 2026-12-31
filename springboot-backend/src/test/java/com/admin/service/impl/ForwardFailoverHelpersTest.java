package com.admin.service.impl;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import com.admin.common.utils.PortRanges;
import com.admin.entity.Node;
import java.util.BitSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ForwardFailoverHelpersTest {

    @Test
    void outAddressesBracketIpv6AndKeepOrder() {
        assertEquals(Arrays.asList("1.1.1.1:2000", "[2001:db8::1]:2000", "node.example.com:2000"),
                ForwardServiceImpl.buildOutAddrs(Arrays.asList("1.1.1.1", "2001:db8::1", "node.example.com"), 2000));
    }

    @Test
    void firstFreePortSkipsUsedPortsAndRespectsTheRange() {
        Node node = new Node();
        node.setPortSta(2000);
        node.setPortEnd(2010);
        Set<Integer> used = Set.of(2000, 2001, 2003);
        assertEquals(2002, PortRanges.firstFree(PortRanges.allowed(node), used));
        node.setPortEnd(2001);
        assertNull(PortRanges.firstFree(PortRanges.allowed(node), used));

        node.setPortRanges("2000-2001,3000-3002,65535");
        BitSet common = PortRanges.allowed(node);
        assertEquals(3000, PortRanges.firstFree(common, used));
        node.setPortSta(2500);
        node.setPortEnd(3001);
        node.setPortRanges("2500-3001,65535");
        common.and(PortRanges.allowed(node));
        assertEquals(65535, PortRanges.firstFree(common, Set.of(3000, 3001)));
        assertNull(PortRanges.firstFree(common, Set.of(3000, 3001, 65535)));
        node.setPortRanges("");
        node.setPortEnd(2999);
        common.and(PortRanges.allowed(node));
        assertNull(PortRanges.firstFree(common, used));
    }

    @Test
    void rejectsInvalidSegmentsAndMismatchedLegacyBounds() {
        for (String text : Arrays.asList("443,", "443,0", "443,65536", "443,4-2", "443,,80", "444,80")) {
            assertThrows(IllegalArgumentException.class, () -> PortRanges.validate(text, 443, 443));
        }
    }
}
