package com.admin.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FluxNodeUtilLimiterTest {

    @Test
    void publishesExactBytesPerSecondForBothDirections() {
        assertEquals("$ 125000B 125000B", FluxNodeUtil.createLimiterData("fwd_42", 1).getJSONArray("limits").getString(0));
        assertEquals("$ 250000B 250000B", FluxNodeUtil.createLimiterData("fwd_42", 2).getJSONArray("limits").getString(0));
        assertEquals("$ 1250000B 1250000B", FluxNodeUtil.createLimiterData("fwd_42", 10).getJSONArray("limits").getString(0));
        assertEquals("$ 268435455875000B 268435455875000B",
                FluxNodeUtil.createLimiterData("fwd_42", Integer.MAX_VALUE).getJSONArray("limits").getString(0));
    }
}
