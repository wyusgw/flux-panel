package com.admin.config;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.InetSocketAddress;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NodeSourceIpTest {
    @Test
    void onlyConfiguredProxyCanSupplyAnIpLiteral() {
        var interceptor = new WebSocketInterceptor();
        var request = mock(ServerHttpRequest.class);
        var headers = new HttpHeaders();
        when(request.getHeaders()).thenReturn(headers);
        when(request.getRemoteAddress()).thenReturn(new InetSocketAddress("192.0.2.1", 12345));
        headers.set("X-Real-IP", "203.0.113.10");
        assertEquals("192.0.2.1", interceptor.nodeSourceIp(request));
        ReflectionTestUtils.setField(interceptor, "trustedProxy", "192.0.2.1");
        assertEquals("203.0.113.10", interceptor.nodeSourceIp(request));
        headers.set("X-Real-IP", "2001:db8::10");
        assertEquals("2001:db8::10", interceptor.nodeSourceIp(request));
        headers.set("X-Real-IP", "example.com");
        assertNull(interceptor.nodeSourceIp(request));
        headers.clear();
        assertNull(interceptor.nodeSourceIp(request));
    }
}
