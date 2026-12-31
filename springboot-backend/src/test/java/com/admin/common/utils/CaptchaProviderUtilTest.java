package com.admin.common.utils;

import com.admin.entity.ViteConfig;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.admin.common.utils.CaptchaProviderUtil.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CaptchaProviderUtilTest {
    private ViteConfigService settings(String provider, String siteKey, String secret) {
        var service = mock(ViteConfigService.class);
        String prefix = "captcha_" + provider.toLowerCase(java.util.Locale.ROOT) + "_";
        var values = Map.of("captcha_enabled", "true", "captcha_provider", provider,
                prefix + "site_key", siteKey, prefix + "secret_key", secret);
        when(service.getOne(any())).thenAnswer(call -> {
            QueryWrapper<ViteConfig> query = call.getArgument(0);
            query.getSqlSegment();
            var config = new ViteConfig();
            config.setValue(values.get(query.getParamNameValuePairs().values().iterator().next()));
            return config;
        });
        return service;
    }

    @Test
    void hcaptchaRequiresBothKeysAndSiteSettingsPermission() {
        assertEquals(MODE_NONE, resolveMode(mock(ViteConfigService.class)));
        assertEquals(MODE_BUILT_IN, resolveMode(settings("HCAPTCHA", " ", "secret")));
        assertEquals(MODE_BUILT_IN, resolveMode(settings("HCAPTCHA", "site", "")));
        assertEquals(MODE_BUILT_IN, resolveMode(settings("UNKNOWN", "site", "secret")));
        for (String key : new String[]{"captcha_hcaptcha_site_key", "captcha_hcaptcha_secret_key"}) {
            assertTrue(MenuPermission.allowsConfigKey("config", key));
            assertFalse(MenuPermission.allowsConfigKey("pushNotification", key));
        }
    }

    @Test
    void verifiesHcaptchaTokenAgainstConfiguredSite() {
        var service = settings("HCAPTCHA", " site ", " secret ");
        assertEquals(4, resolveMode(service));
        assertTrue(verifyToken(service, MODE_HCAPTCHA, " token ", "2001:db8::1", (url, form) -> {
            assertEquals("https://api.hcaptcha.com/siteverify", url);
            assertEquals(Map.of("sitekey", "site", "secret", "secret", "response", "token",
                    "remoteip", "2001:db8::1"), form);
            return "{\"success\":true}";
        }));
    }

    @Test
    void rejectsMissingOrInvalidResponsesAndNetworkErrors() {
        var service = settings("HCAPTCHA", "site", "secret");
        assertFalse(verifyToken(service, MODE_HCAPTCHA, " ", null, (url, form) -> fail()));
        assertFalse(verifyToken(service, 99, "token", null, (url, form) -> fail()));
        for (String body : new String[]{"{}", "{\"success\":false}", "{\"success\":\"true\"}", "invalid"}) {
            assertFalse(verifyToken(service, MODE_HCAPTCHA, "token", null, (url, form) -> body));
        }
        assertFalse(verifyToken(service, MODE_HCAPTCHA, "token", null, (url, form) -> {
            throw new IllegalStateException("timeout");
        }));
    }

    @Test
    void existingProvidersKeepTheirLoginModesAndForms() {
        for (String name : new String[]{"GOOGLE", "CLOUDFLARE"}) {
            var service = settings(name, "site", "secret");
            int mode = resolveMode(service);
            assertEquals(name.equals("GOOGLE") ? 2 : 3, mode);
            assertTrue(verifyToken(service, mode, "token", null, (url, form) -> {
                assertEquals(name.equals("GOOGLE") ? "https://www.google.com/recaptcha/api/siteverify"
                        : "https://challenges.cloudflare.com/turnstile/v0/siteverify", url);
                assertEquals(Map.of("secret", "secret", "response", "token"), form);
                return "{\"success\":true}";
            }));
        }
    }
}
