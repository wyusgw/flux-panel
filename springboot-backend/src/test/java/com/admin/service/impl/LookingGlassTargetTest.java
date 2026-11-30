package com.admin.service.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LookingGlassTargetTest {

    @Test
    void acceptsIpv6WithOptionalBracketedPortAndKeepsBareIpv6Intact() {
        assertEquals(new LookingGlassServiceImpl.DiagnosisTarget("2001:db8::1234", 80),
                LookingGlassServiceImpl.parseTarget("2001:db8::1234"));
        assertEquals(new LookingGlassServiceImpl.DiagnosisTarget("2001:db8::1234", 443),
                LookingGlassServiceImpl.parseTarget("[2001:db8::1234]:443"));
        assertEquals(new LookingGlassServiceImpl.DiagnosisTarget("::1", 80),
                LookingGlassServiceImpl.parseTarget("[::1]"));
        assertNull(LookingGlassServiceImpl.parseTarget("[::1]:65536"));
        assertNull(LookingGlassServiceImpl.parseTarget("example.org:abc"));
    }

    @Test
    void masksCompressedMappedAndScopedIpv6AndIpv4InDiagnosticText() {
        assertEquals("1 [••••:••••]:443  8.91ms\n2 ••••:••••  ••••:••••.  •••.•••.•••.•••",
                LookingGlassServiceImpl.maskIpAddresses(
                        "1 [2001:db8::1234]:443  8.91ms\n2 fe80::1234%eth0  ::ffff:192.0.2.1.  192.0.2.1"));
    }
}
