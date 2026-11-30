package com.admin.common.task;

import com.admin.entity.ViteConfig;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelegramPollingTaskTest {

    @Test
    void switchingBotsUsesTheNewCredentialCursorOnly() {
        var task = new TelegramPollingTask();
        task.viteConfigService = mock(ViteConfigService.class);
        String previousToken = "123:fixture-previous-bot";
        String newToken = "456:fixture-new-bot";
        Map<String, String> offsets = new java.util.HashMap<>(Map.of(
                "telegram_update_offset", "9500", TelegramPollingTask.offsetKey(previousToken), "8000"));
        when(task.viteConfigService.getOne(any())).thenAnswer(call -> {
            QueryWrapper<?> query = call.getArgument(0);
            query.getSqlSegment();
            String name = (String) query.getParamNameValuePairs().values().iterator().next();
            if (!offsets.containsKey(name)) {
                return null;
            }
            var config = new ViteConfig();
            config.setValue(offsets.get(name));
            return config;
        });

        assertFalse(TelegramPollingTask.offsetKey(newToken).contains(newToken));
        assertEquals(8000L, task.readOffset(previousToken));
        assertEquals(0L, task.readOffset(newToken));
        offsets.put(TelegramPollingTask.offsetKey(newToken), "20");
        offsets.put(TelegramPollingTask.offsetKey(previousToken), "8010");
        assertEquals(20L, task.readOffset(newToken));
        assertEquals(8010L, task.readOffset(previousToken));
    }

    @Test
    void normalizeCommandStripsBotUsername() {
        assertEquals("/help", TelegramPollingTask.normalizeCommand("/help@demo_bot"));
        assertEquals("/bind ABC123", TelegramPollingTask.normalizeCommand("/bind@demo_bot ABC123"));
        assertEquals("/bind ABC123", TelegramPollingTask.normalizeCommand("/bind ABC123"));
        assertEquals("/start", TelegramPollingTask.normalizeCommand("/start"));
        assertEquals("hello@x", TelegramPollingTask.normalizeCommand("hello@x"));
    }

    @Test
    void menuCommandsAreValid() {
        for (String[] c : TelegramPollingTask.MENU_COMMANDS) {
            assertTrue(c[0].matches("[a-z0-9_]{1,32}"), c[0]);
            assertTrue(c[1].length() >= 1 && c[1].length() <= 256, c[1]);
        }
    }
}
