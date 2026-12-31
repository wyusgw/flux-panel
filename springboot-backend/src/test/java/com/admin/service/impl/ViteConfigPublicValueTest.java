package com.admin.service.impl;

import com.admin.common.interceptor.JwtInterceptor;
import com.admin.common.utils.JwtUtil;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;

class ViteConfigPublicValueTest {

    @Test
    void secretsAreHiddenFromEveryoneButRealAdmin() {
        assertTrue(ViteConfigServiceImpl.isSecretConfig("captcha_google_secret_key"));
        assertTrue(ViteConfigServiceImpl.isSecretConfig("captcha_hcaptcha_secret_key"));
        assertFalse(ViteConfigServiceImpl.isSecretConfig("captcha_hcaptcha_site_key"));
        assertTrue(ViteConfigServiceImpl.isSecretConfig("telegram_bot_token"));
        assertTrue(ViteConfigServiceImpl.isSecretConfig("telegram_webhook_url"));
        assertFalse(ViteConfigServiceImpl.isSecretConfig("captcha_google_site_key"));
        assertFalse(ViteConfigServiceImpl.isSecretConfig("app_name"));
    }

    @Test
    void paymentChannelsKeepPublicFieldsAndLoseCredentials() {
        String raw = "[{\"id\":\"a\",\"name\":\"Pay\",\"type\":\"epay\",\"enabled\":true,\"token\":\"EXTRA\",\"config\":{\"url\":\"https://x\",\"pid\":\"1\",\"secret\":\"SECRET\"}}]";
        String result = ViteConfigServiceImpl.publicValue("payment_config_json", raw);
        assertFalse(result.contains("SECRET"));
        assertFalse(result.contains("EXTRA"));
        assertFalse(result.contains("https://x"));
        assertFalse(result.contains("config"));
        assertTrue(ViteConfigServiceImpl.publicValue("payment_config_json", raw.replace("SECRET", " "))
                .contains("\"enabled\":false"));
        assertTrue(result.contains("\"name\":\"Pay\""));
        assertTrue(result.contains("\"enabled\":true"));
    }

    @Test
    void paymentChannelsExposeFeeRateAndPayTypes() {
        String raw = "[{\"id\":\"a\",\"type\":\"epay\",\"payTypes\":[\"wxpay\"],\"config\":{\"secret\":\"SECRET\",\"feeRate\":\"3\"}}]";
        String result = ViteConfigServiceImpl.publicValue("payment_config_json", raw);
        assertFalse(result.contains("SECRET"));
        assertTrue(result.contains("\"feeRate\":\"3\""));
        assertTrue(result.contains("\"payTypes\":[\"wxpay\"]"));
    }

    @Test
    void brokenPaymentConfigNeverLeaksOriginalText() {
        assertEquals("[]", ViteConfigServiceImpl.publicValue("payment_config_json", "SECRET not json"));
        assertEquals("[]", ViteConfigServiceImpl.publicValue("payment_config_json", null));
        assertEquals("flux", ViteConfigServiceImpl.publicValue("app_name", "flux"));
    }

    @Test
    void notificationAdminsOnlySeePublicPaymentChannelData() {
        var service = spy(new ViteConfigServiceImpl());
        String rawPayment = """
                [{"id":"a","name":"Pay","type":"epay","enabled":true,"config":{"secret":"payment-secret"}}]
                """;
        String paymentKey = RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS;
        doReturn(List.of(config(paymentKey, rawPayment), config("telegram_bot_token", "bot-token")))
                .when(service).list();
        doAnswer(call -> config(paymentKey, rawPayment)).when(service).getOne(any());
        var user = new User();
        user.setId(1L);
        user.setRoleId(0);
        user.setStatus(1);
        user.setMenuPermissions("pushNotification");
        var request = new MockHttpServletRequest();
        var previous = RequestContextHolder.getRequestAttributes();
        Object previousSecret = ReflectionTestUtils.getField(JwtUtil.class, "SECRET_KEY");
        try {
            ReflectionTestUtils.setField(JwtUtil.class, "SECRET_KEY", "test-secret");
            request.addHeader("Authorization", JwtUtil.generateToken(user));
            request.setAttribute(JwtInterceptor.AUTHENTICATED_USER, user);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            var notifyView = (Map<?, ?>) service.getConfigs().getData();
            assertEquals("bot-token", notifyView.get("telegram_bot_token"));
            assertEquals(ViteConfigServiceImpl.publicValue(paymentKey, rawPayment), notifyView.get(paymentKey));
            assertFalse(((ViteConfig) service.getConfigByName(paymentKey).getData()).getValue().contains("payment-secret"));

            user.setMenuPermissions("config");
            var siteView = (Map<?, ?>) service.getConfigs().getData();
            assertFalse(siteView.containsKey("telegram_bot_token"));
            assertEquals(rawPayment, siteView.get(paymentKey));
            assertEquals(rawPayment, ((ViteConfig) service.getConfigByName(paymentKey).getData()).getValue());
        } finally {
            RequestContextHolder.setRequestAttributes(previous);
            ReflectionTestUtils.setField(JwtUtil.class, "SECRET_KEY", previousSecret);
        }
    }

    private static ViteConfig config(String name, String value) {
        var config = new ViteConfig();
        config.setName(name);
        config.setValue(value);
        return config;
    }
}
