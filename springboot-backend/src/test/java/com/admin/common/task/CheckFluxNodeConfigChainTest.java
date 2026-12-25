package com.admin.common.task;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CheckFluxNodeConfigChainTest {

    @Test
    void hopNumberInTheNameMapsToTheHopIndex() {
        assertEquals(0, CheckFluxNodeConfigAsync.chainHopIndex("h1"));
        assertEquals(2, CheckFluxNodeConfigAsync.chainHopIndex("h3"));
        assertNull(CheckFluxNodeConfigAsync.chainHopIndex("h0"));
        assertNull(CheckFluxNodeConfigAsync.chainHopIndex("x1"));
        assertNull(CheckFluxNodeConfigAsync.chainHopIndex("h"));
        assertNull(CheckFluxNodeConfigAsync.chainHopIndex(null));
    }
}
