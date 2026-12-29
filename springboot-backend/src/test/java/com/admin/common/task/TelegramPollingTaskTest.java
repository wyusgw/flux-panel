package com.admin.common.task;

import com.admin.common.utils.TelegramLanguage;
import com.admin.common.utils.TelegramBotUtil;
import com.admin.entity.ViteConfig;
import com.admin.entity.User;
import com.admin.service.UserService;
import java.util.List;
import java.util.ArrayList;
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

    private static class FakeBot extends TelegramPollingTask {
        final List<String> messages = new ArrayList<>();
        final List<List<String[]>> menus = new ArrayList<>();

        @Override boolean reply(String token, String chatId, String message) {
            messages.add(message);
            return true;
        }

        @Override boolean installMenu(String token, List<String[]> commands) {
            menus.add(commands);
            return true;
        }
    }

    @Test
    void menuTracksLanguageAndBotWithoutRepeatingUpdates() {
        FakeBot bot = new FakeBot();
        bot.ensureMenuCommands("bot", TelegramLanguage.ENGLISH);
        bot.ensureMenuCommands("bot", TelegramLanguage.ENGLISH);
        bot.ensureMenuCommands("bot", TelegramLanguage.TRADITIONAL);
        bot.ensureMenuCommands("other", TelegramLanguage.TRADITIONAL);
        assertEquals(3, bot.menus.size());
        assertEquals("Get started", bot.menus.get(0).get(0)[1]);
        assertEquals("開始使用", bot.menus.get(1).get(0)[1]);
        for (var menu : bot.menus) {
            assertEquals(List.of("start", "invite", "bind", "unbind", "help"),
                    menu.stream().map(command -> command[0]).toList());
        }
    }

    @Test
    void commandRepliesUseCurrentLanguageAndKeepNamesIntact() {
        FakeBot bot = new FakeBot();
        bot.userService = mock(UserService.class);
        User user = new User();
        user.setPanelLanguage("en");
        when(bot.userService.getOne(any())).thenReturn(user);
        var update = new TelegramBotUtil.TelegramUpdate();
        update.chatId = "100";
        update.text = "/help";
        bot.handleUpdate("bot", update);
        assertTrue(bot.messages.get(0).startsWith("Available commands:"));
        update.text = "/invite";
        update.privateChat = false;
        bot.handleUpdate("bot", update);
        assertTrue(bot.messages.get(1).contains("private chat"));
        user.setPanelLanguage("zh-TW");
        update.text = "/bind";
        bot.handleUpdate("bot", update);
        assertTrue(bot.messages.get(2).contains("綁定碼"));
        user.setUser("香港%s$1");
        user.setTelegramBindTime(System.currentTimeMillis());
        when(bot.userService.update(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(true);
        update.text = "/bind ABC";
        bot.handleUpdate("bot", update);
        assertTrue(bot.messages.get(3).contains("香港%s$1 綁定成功"));
    }

    @Test
    void privateInviteReplyUsesLocalizedTextAndOriginalCode() {
        FakeBot bot = new FakeBot();
        bot.viteConfigService = mock(ViteConfigService.class);
        when(bot.viteConfigService.getOne(any())).thenAnswer(invocation -> {
            QueryWrapper<?> wrapper = invocation.getArgument(0);
            wrapper.getSqlSegment();
            ViteConfig config = new ViteConfig();
            config.setValue(wrapper.getParamNameValuePairs().containsValue("invite_require_telegram") ? "true" : "en");
            return config;
        });
        bot.userService = mock(UserService.class);
        User account = new User();
        account.setPanelLanguage("en");
        when(bot.userService.getOne(any())).thenReturn(account);
        bot.inviteVerification = mock(com.admin.service.InviteTelegramVerification.class);
        org.mockito.Mockito.doAnswer(invocation -> {
            java.util.function.Predicate<String> send = invocation.getArgument(1);
            assertTrue(send.test("000123"));
            return null;
        }).when(bot.inviteVerification).issue(any(), any());
        var update = new TelegramBotUtil.TelegramUpdate();
        update.text = "/start invite";
        update.chatId = "100";
        update.privateChat = true;
        bot.handleUpdate("bot", update);
        assertEquals(List.of("Registration code (valid for 10 minutes, do not share): 000123"), bot.messages);
    }

    @Test
    void menuCommandsAreValid() {
        for (String[] c : TelegramPollingTask.MENU_COMMANDS) {
            assertTrue(c[0].matches("[a-z0-9_]{1,32}"), c[0]);
            assertTrue(c[1].length() >= 1 && c[1].length() <= 256, c[1]);
        }
    }
}
