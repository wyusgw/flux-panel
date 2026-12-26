package com.admin.service.impl;

import com.admin.common.utils.NotificationUtil;
import com.admin.entity.User;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class TelegramBindCodeTest {
    private final UserServiceImpl service = spy(new UserServiceImpl());
    private final NotificationUtil notifications = mock(NotificationUtil.class);

    @BeforeEach
    void setUp() {
        var request = new MockHttpServletRequest();
        var payload = Base64.getUrlEncoder().encodeToString(
                "{\"sub\":2,\"role_id\":1}".getBytes(StandardCharsets.UTF_8));
        request.addHeader("Authorization", "fixture." + payload + ".fixture");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        var user = new User();
        user.setId(2L);
        doReturn(user).when(service).getById(2);
        ReflectionTestUtils.setField(service, "notificationUtil", notifications);
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void disabledBotReturnsNoticeWithoutChangingBindCode() {
        when(notifications.isTelegramEnabled()).thenReturn(false);
        var result = service.getTelegramBindCode();
        assertEquals(409, result.getCode());
        assertEquals("本站未启用 Telegram Bot", result.getMsg());
        assertNull(result.getData());
        verify(service, never()).update(any(Wrapper.class));
    }

    @Test
    void enabledBotIssuesBindCode() {
        when(notifications.isTelegramEnabled()).thenReturn(true);
        ReflectionTestUtils.setField(service, "viteConfigService", mock(ViteConfigService.class));
        doReturn(true).when(service).update(any(Wrapper.class));
        var result = service.getTelegramBindCode();
        assertEquals(0, result.getCode());
        assertNotNull(((Map<?, ?>) result.getData()).get("code"));
        verify(service).update(any(Wrapper.class));
    }
}
