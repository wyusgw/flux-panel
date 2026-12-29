package com.admin.common.task;

import cn.hutool.crypto.digest.DigestUtil;
import com.admin.common.utils.TelegramBotUtil;
import com.admin.common.utils.TelegramLanguage;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.service.UserService;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import javax.annotation.Resource;
import java.util.Arrays;
import java.util.List;

/**
 * Telegram 更新处理任务：默认定期拉取 getUpdates 长轮询，处理 /start、/bind 绑定命令，
 * 避免要求面板具备公网可达的 HTTPS 入口；若在推送通知页配置了 Webhook URL，则改为
 * {@link com.admin.controller.TelegramWebhookController} 被动接收推送、直接调用本类的
 * {@link #handleUpdate} 处理同一套指令，此时本任务的轮询会自动跳过（两者不能同时使用）。
 */
@Slf4j
@Configuration
@EnableScheduling
public class TelegramPollingTask {

    private static final long BIND_CODE_TTL_MS = 10 * 60 * 1000L;

    @Resource
    com.admin.service.InviteTelegramVerification inviteVerification;

    @Resource
    UserService userService;

    @Resource
    ViteConfigService viteConfigService;

    /** 机器人菜单命令：{命令, 说明}，与 handleUpdate 支持的指令保持一致 */
    static final List<String[]> MENU_COMMANDS = Arrays.asList(
            new String[]{"start", "开始使用"},
            new String[]{"invite", "领取邀请注册的 Telegram 验证码"},
            new String[]{"bind", "绑定账号：/bind 绑定码"},
            new String[]{"unbind", "解除这个 Telegram 绑定的全部账号"},
            new String[]{"help", "查看可用指令"}
    );

    private record MenuKey(String token, TelegramLanguage language) {}
    private MenuKey installedMenu;
    private MenuKey failedMenu;
    /** 上次设置失败的时间，失败后 10 分钟内不重试，避免每 3 秒刷一次告警日志 */
    private volatile long menuCommandsFailedAt;
    private static final long MENU_COMMANDS_RETRY_MS = 10 * 60 * 1000L;

    @Scheduled(fixedDelay = 3000)
    public void poll() {
        try {
            if (!"true".equals(getConfigValue("telegram_enabled"))) {
                return;
            }
            String token = getConfigValue("telegram_bot_token");
            if (token == null || token.isEmpty()) {
                return;
            }
            ensureMenuCommands(token, TelegramLanguage.SIMPLIFIED);
            String webhookUrl = getConfigValue("telegram_webhook_url");
            if (webhookUrl != null && !webhookUrl.isEmpty()) {
                // 已配置 Webhook：Telegram 不允许同一个 Bot 同时使用 getUpdates 长轮询，跳过本次轮询
                return;
            }

            long offset = readOffset(token);
            List<TelegramBotUtil.TelegramUpdate> updates = TelegramBotUtil.getUpdates(token, offset);
            if (updates.isEmpty() || !token.equals(getConfigValue("telegram_bot_token"))) {
                return;
            }

            long maxUpdateId = offset - 1;
            for (TelegramBotUtil.TelegramUpdate update : updates) {
                maxUpdateId = Math.max(maxUpdateId, update.updateId);
                handleUpdate(token, update);
            }
            setConfigValue(offsetKey(token), String.valueOf(maxUpdateId + 1));
        } catch (Exception e) {
            log.warn("Telegram 轮询任务异常: {}", e.getMessage());
        }
    }

    // A response from an old bot can only move that bot's cursor, even during a token change.
    static String offsetKey(String token) {
        return "telegram_token_offset_" + DigestUtil.sha256Hex(token);
    }

    long readOffset(String token) {
        String value = getConfigValue(offsetKey(token));
        try {
            return value == null ? 0L : Math.max(0L, Long.parseLong(value));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private TelegramLanguage language(String chatId) {
        User account = userService.getOne(new QueryWrapper<User>().select("panel_language")
                .eq("telegram_chat_id", chatId).orderByAsc("id").last("LIMIT 1"));
        return TelegramLanguage.from(account == null ? null : account.getPanelLanguage());
    }

    static List<String[]> menuCommands(TelegramLanguage language) {
        return MENU_COMMANDS.stream().map(command -> new String[]{command[0], language.text(command[1])}).toList();
    }

    // Refresh both webhook and polling menus when the token changes.
    synchronized void ensureMenuCommands(String token, TelegramLanguage language) {
        MenuKey key = new MenuKey(token, language);
        if (key.equals(installedMenu)) return;
        long now = System.currentTimeMillis();
        if (key.equals(failedMenu) && now - menuCommandsFailedAt < MENU_COMMANDS_RETRY_MS) return;
        if (installMenu(token, menuCommands(language))) {
            installedMenu = key;
            failedMenu = null;
        } else {
            failedMenu = key;
            menuCommandsFailedAt = now;
        }
    }

    boolean installMenu(String token, List<String[]> commands) {
        return TelegramBotUtil.setMyCommands(token, commands);
    }

    boolean reply(String token, String chatId, String message) {
        return TelegramBotUtil.sendMessage(token, chatId, message);
    }

    private static final String HELP_TEXT = "可用指令：\n/bind <绑定码> 绑定账号（在个人中心获取绑定码，可绑定多个账号）\n/unbind 解除这个 Telegram 绑定的全部账号\n/help 查看本帮助";

    /**
     * 处理一条 Telegram 更新（/bind、/unbind、/help 等指令），轮询与 Webhook 两种模式共用。
     */
    public void handleUpdate(String token, TelegramBotUtil.TelegramUpdate update) {
        if (update.text == null) return;
        TelegramLanguage lang = language(update.chatId);
        String text = normalizeCommand(update.text.trim());

        if (text.equals("/invite") || text.equals("/start invite")) {
            if (!update.privateChat) {
                reply(token, update.chatId, lang.text("请在与机器人的私聊中领取验证码"));
            } else if ("true".equals(getConfigValue("invite_require_telegram"))) {
                inviteVerification.issue(update.chatId, code -> reply(token, update.chatId,
                        lang.text("邀请注册验证码（10 分钟有效，仅供本人使用）：") + code));
            } else {
                reply(token, update.chatId, lang.text("当前注册无需 Telegram 验证码"));
            }
            return;
        }

        if (text.equals("/bind")) {
            // 从菜单点选 /bind 时不带绑定码，提示用法
            reply(token, update.chatId, lang.text("请发送 /bind <绑定码>，绑定码在个人中心获取"));
            return;
        }

        if (text.equals("/unbind") || text.startsWith("/unbind ")) {
            handleUnbind(token, update, lang);
            return;
        }
        if (text.equals("/help") || text.equals("/start")) {
            reply(token, update.chatId, lang.text(HELP_TEXT));
            return;
        }

        String code;
        if (text.startsWith("/start ")) {
            code = text.substring(7).trim();
        } else if (text.startsWith("/bind ")) {
            code = text.substring(6).trim();
        } else {
            reply(token, update.chatId, lang.text("无法识别的指令，发送 /help 查看可用指令"));
            return;
        }
        if (code.isEmpty()) {
            reply(token, update.chatId, lang.text(HELP_TEXT));
            return;
        }

        User user = userService.getOne(new QueryWrapper<User>().eq("telegram_bind_code", code));
        if (user == null) {
            reply(token, update.chatId, lang.text("绑定码无效，请在个人中心重新获取"));
            return;
        }
        TelegramLanguage bindLanguage = TelegramLanguage.from(user.getPanelLanguage());
        if (user.getTelegramBindTime() == null || System.currentTimeMillis() - user.getTelegramBindTime() > BIND_CODE_TTL_MS) {
            reply(token, update.chatId, bindLanguage.text("绑定码已过期，请在个人中心重新获取"));
            return;
        }

        boolean updated = userService.update(new UpdateWrapper<User>()
                .eq("id", user.getId())
                .eq("telegram_bind_code", code)
                .eq("telegram_bind_time", user.getTelegramBindTime())
                .set("telegram_chat_id", update.chatId)
                .set("telegram_bind_code", null)
                .set("telegram_bind_time", null)
                .set("updated_time", System.currentTimeMillis()));

        reply(token, update.chatId, updated
                ? bindLanguage.text("账号 %s 绑定成功！后续将通过 Telegram 接收该账号的推送通知。可以用其他账号的绑定码继续绑定。").formatted(user.getUser())
                : bindLanguage.text("绑定未保存，请在个人中心重新获取绑定码"));
    }

    /** 去掉指令后的 @机器人用户名（如 /help@xxx_bot），群组里点选菜单命令时会带上 */
    static String normalizeCommand(String text) {
        if (!text.startsWith("/")) return text;
        int space = text.indexOf(' ');
        String command = space < 0 ? text : text.substring(0, space);
        int at = command.indexOf('@');
        if (at < 0) return text;
        return command.substring(0, at) + (space < 0 ? "" : text.substring(space));
    }

    /** 一个 Telegram 可以关联多个账号，/unbind 解除它关联的全部账号；只解除某一个账号在个人中心操作 */
    private void handleUnbind(String token, TelegramBotUtil.TelegramUpdate update, TelegramLanguage lang) {
        int count = userService.getBaseMapper().update(null, new UpdateWrapper<User>()
                .eq("telegram_chat_id", update.chatId)
                .set("telegram_chat_id", null)
                .set("updated_time", System.currentTimeMillis()));
        reply(token, update.chatId, count > 0
                ? lang.text("已解除 %s 个账号的绑定，将不再接收这些账号的推送通知").formatted(count)
                : lang.text("当前未绑定任何账号"));
    }

    private String getConfigValue(String name) {
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        return config != null ? config.getValue() : null;
    }

    private void setConfigValue(String name, String value) {
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        if (config != null) {
            config.setValue(value);
            config.setTime(System.currentTimeMillis());
            viteConfigService.updateById(config);
        } else {
            ViteConfig newConfig = new ViteConfig();
            newConfig.setName(name);
            newConfig.setValue(value);
            newConfig.setTime(System.currentTimeMillis());
            viteConfigService.save(newConfig);
        }
    }
}
