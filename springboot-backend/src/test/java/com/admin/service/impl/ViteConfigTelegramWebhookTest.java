package com.admin.service.impl;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ViteConfigTelegramWebhookTest {
    @Test
    void updatingTheBotReplacesTheTokenInThePanelWebhookPath() {
        String url = "https://panel.example.test:8443/prefix%20one/api/v1/telegram/webhook/123:old?x=a%26b#ref";

        assertEquals("https://panel.example.test:8443/prefix%20one/api/v1/telegram/webhook/456:new?x=a%26b#ref",
                ViteConfigServiceImpl.webhookUrlForToken(url, "456:new"));
    }

    @Test
    void compatibleUrlsArePreservedAndQueryTextIsNotRewritten() {
        String custom = "https://panel.example.test/custom?path=/api/v1/telegram/webhook/123:old";
        String matching = "https://panel.example.test/api/v1/telegram/webhook/456:new";

        assertEquals(custom, ViteConfigServiceImpl.webhookUrlForToken(custom, "456:new"));
        assertEquals(matching, ViteConfigServiceImpl.webhookUrlForToken(matching, "456:new"));
    }
}
