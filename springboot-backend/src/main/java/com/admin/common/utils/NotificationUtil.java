package com.admin.common.utils;

import com.admin.entity.DeviceGroup;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.PackagePlan;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.mapper.ForwardMapper;
import com.admin.service.DeviceGroupService;
import com.admin.service.NodeService;
import com.admin.service.TaskQueueService;
import com.admin.service.TelegramSendLogService;
import com.admin.service.UserService;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 个人中心「推送信息」的实际发送方：充值到账、设备离线/恢复、自动续费结果、到期/流量提醒的 Telegram 通知。
 * 所有方法均对异常静默降级，绝不影响调用方的主流程（充值确认、节点连接处理）。
 * <p>
 * 每类通知的正文支持管理员在推送设置页自定义模板（{@code telegram_tpl_*} 配置项，占位符用 {xxx} 表示，
 * 未配置时使用 DEFAULT_TPL_* 常量作为默认值）；标题固定由代码生成（默认纯文本——Telegram 的
 * sendMessage 不支持在文本里内嵌真实图标，emoji 是唯一的图形化选项；仅管理员的设备离线/恢复通知按要求在标题前加红/绿圆点 emoji，其余通知保持纯文字），
 * 与正文一起以 Telegram HTML 富文本格式（parse_mode=HTML）发送。占位符对应的变量值一律做 HTML 转义，
 * 避免用户可控内容（节点名、失败原因等）破坏消息格式；管理员自己填写的模板文本本身不转义。
 * </p>
 */
@Slf4j
@Component
public class NotificationUtil {

    private static final String PARSE_MODE_HTML = "HTML";

    /** 红色圆点 / 绿色圆点 emoji（用 Unicode 转义书写，避免源码文件编码问题） */
    private static final String EMOJI_RED_CIRCLE = "\uD83D\uDD34";
    private static final String EMOJI_GREEN_CIRCLE = "\uD83D\uDFE2";

    private static final String DEFAULT_TPL_PAYMENT_SUCCESS = "金额：¥{amount}\n当前余额：¥{balance}";
    private static final String DEFAULT_TPL_DEVICE_OFFLINE = "设备「{name}」已离线";
    private static final String DEFAULT_TPL_DEVICE_ONLINE = "设备「{name}」已恢复在线";
    private static final String DEFAULT_TPL_RENEW_SUCCESS = "扣款金额：¥{amount}";
    private static final String DEFAULT_TPL_RENEW_FAILED = "原因：{reason}";
    private static final String DEFAULT_TPL_EXPIRY_REMINDER = "您的套餐将于 {days} 天后到期，请及时续费";
    private static final String DEFAULT_TPL_FLOW_REMINDER = "您的套餐流量已使用 {percent}%，即将用尽，请留意";
    private static final long MILLIS_PER_DAY = 24 * 60 * 60 * 1000L;
    private static final int DEFAULT_EXPIRY_REMINDER_DAYS = 7;
    private static final double DEFAULT_FLOW_ALERT_PERCENT = 90.0;

    @Resource
    private UserService userService;

    @Resource
    private ForwardMapper forwardMapper;

    @Resource
    private DeviceGroupService deviceGroupService;

    @Resource
    @Lazy
    private NodeService nodeService;

    @Resource
    private ViteConfigService viteConfigService;

    @Resource
    @Lazy
    private TaskQueueService taskQueueService;

    @Resource
    @Lazy
    private TelegramSendLogService telegramSendLogService;

    /**
     * 充值成功通知
     */
    public void notifyPaymentSuccess(User user, BigDecimal amount, BigDecimal newBalance) {
        try {
            if (user == null || isBlank(user.getTelegramChatId())) return;
            if (user.getNotifyPaymentMode() == null || user.getNotifyPaymentMode() != 1) return;
            if (!isTelegramEnabled() || isBlank(getConfigValue("telegram_bot_token"))) return;

            TelegramLanguage lang = notificationLanguage(user);
            Map<String, String> vars = new LinkedHashMap<>();
            vars.put("amount", escapeHtml(amount.toPlainString()));
            vars.put("balance", escapeHtml(newBalance.toPlainString()));
            String text = buildMessage(lang, lang.text("充值成功"), user, render(lang, "telegram_tpl_payment_success", DEFAULT_TPL_PAYMENT_SUCCESS, vars));
            sendWithRetry(user.getId(), user.getTelegramChatId(), text, "PAYMENT_SUCCESS");
        } catch (Exception e) {
            log.warn("发送充值通知失败: {}", e.getMessage());
        }
    }

    /**
     * 设备离线/恢复通知
     */
    public void notifyDeviceStatus(Node node, boolean online) {
        try {
            if (node == null || node.getId() == null) return;
            if (!isTelegramEnabled() || isBlank(getConfigValue("telegram_bot_token"))) return;

            List<Long> deviceGroupIds = deviceGroupsOf(node.getId());

            List<User> candidates = userService.list(new QueryWrapper<User>()
                    .orderByAsc("id").ne("notify_device_mode", 0)
                    .isNotNull("telegram_chat_id"));

            Map<String, String> vars = new LinkedHashMap<>();
            vars.put("name", escapeHtml(node.getName()));
            String tplKey = online ? "telegram_tpl_device_online" : "telegram_tpl_device_offline";
            String defaultTpl = online ? DEFAULT_TPL_DEVICE_ONLINE : DEFAULT_TPL_DEVICE_OFFLINE;
            String type = online ? "DEVICE_ONLINE" : "DEVICE_OFFLINE";

            // 管理员与普通用户一样只按各自的 notify_device_mode / 设备组范围过滤，
            // 不再无条件接收全部设备上下线通知（否则白名单/黑名单对管理员不生效）。
            // 普通用户还要能看到这个节点，否则能借通知拿到隐藏节点和别人自建节点的名称和上下线时间。
            // 一个 Telegram 可以关联多个账号，同一条设备通知对它们内容完全相同，所以每个 Telegram 只发一条，并列出涉及的账号
            Map<String, List<User>> recipients = new LinkedHashMap<>();
            for (User candidate : candidates) {
                if (User.disabledByAdmin(candidate) || isBlank(candidate.getTelegramChatId())) continue;
                if (!shouldNotifyDevice(candidate, deviceGroupIds)) continue;
                if (!canSeeNode(candidate, node.getId())) continue;
                recipients.computeIfAbsent(candidate.getTelegramChatId(), chatId -> new ArrayList<>()).add(candidate);
            }
            Map<TelegramLanguage, String> bodies = new java.util.EnumMap<>(TelegramLanguage.class);
            for (Map.Entry<String, List<User>> recipient : recipients.entrySet()) {
                List<User> users = recipient.getValue();
                // Shared chats receive one message in the first eligible account's language.
                TelegramLanguage lang = notificationLanguage(users.get(0));
                String body = bodies.computeIfAbsent(lang, key -> render(key, tplKey, defaultTpl, vars));
                JSONObject payload = new JSONObject();
                payload.put("nodeId", node.getId());
                payload.put("recipientIds", users.stream().map(User::getId).collect(Collectors.toList()));
                payload.put("body", body);
                payload.put("language", lang.code);
                sendWithRetry(users.get(0).getId(), recipient.getKey(), buildDeviceMessage(lang, online, users, body), type, payload);
            }
        } catch (Exception e) {
            log.warn("发送设备状态通知失败: {}", e.getMessage());
        }
    }

    public record QueuedMessage(Long userId, String text) {}

    /** 发出消息前重新确认当前绑定、通知偏好和设备可见性。 */
    public QueuedMessage prepareQueuedMessage(JSONObject payload) {
        String type = payload.getString("type");
        if (type == null) {
            return null;
        }
        String chatId = payload.getString("chatId");
        if ("DEVICE_ONLINE".equals(type) || "DEVICE_OFFLINE".equals(type)) {
            Long nodeId = payload.getLong("nodeId");
            JSONArray recipientIds = payload.getJSONArray("recipientIds");
            String body = payload.getString("body");
            if (nodeId == null || recipientIds == null || recipientIds.isEmpty() || body == null) {
                return null;
            }
            boolean online = "DEVICE_ONLINE".equals(type);
            Node node = nodeService.getById(nodeId);
            if (node == null || !Objects.equals(node.getStatus(), online ? 1 : 0)) {
                return null;
            }
            List<Long> groupIds = deviceGroupsOf(nodeId);
            List<User> recipients = userService.listByIds(recipientIds.toJavaList(Long.class)).stream()
                    .filter(user -> isCurrentRecipient(user, chatId) && shouldNotifyDevice(user, groupIds)
                            && canSeeNode(user, nodeId))
                    .collect(Collectors.toList());
            return recipients.isEmpty() ? null : new QueuedMessage(recipients.get(0).getId(),
                    buildDeviceMessage(TelegramLanguage.from(payload.getString("language")), online, recipients, body));
        }

        Long userId = payload.getLong("userId");
        User user = userId == null ? null : userService.getById(userId);
        if (!isCurrentRecipient(user, chatId)) {
            return null;
        }
        boolean enabled = switch (type) {
            case "PAYMENT_SUCCESS" -> Integer.valueOf(1).equals(user.getNotifyPaymentMode());
            case "RENEW_SUCCESS", "RENEW_FAILED" -> isNotifyEnabled(user.getNotifyRenewMode());
            case "EXPIRY_REMINDER" -> isNotifyEnabled(user.getNotifyExpiryMode());
            case "FLOW_REMINDER" -> isNotifyEnabled(user.getNotifyFlowMode());
            default -> false;
        };
        if (!enabled) {
            return null;
        }
        String text = payload.getString("text");
        if ("EXPIRY_REMINDER".equals(type)) {
            long days = daysUntilExpiry(user, System.currentTimeMillis());
            if (days == 0 || days > getExpiryReminderDays()) {
                return null;
            }
            text = expiryReminderText(user, days);
        } else if ("FLOW_REMINDER".equals(type)) {
            double percent = usedFlowPercent(user);
            if (percent < getFlowReminderThreshold()) {
                return null;
            }
            text = flowReminderText(user, percent);
        }
        return new QueuedMessage(userId, text);
    }

    public static long daysUntilExpiry(User user, long now) {
        Long expiry = user.getExpTime();
        return expiry == null || expiry <= now || expiry == PackagePlan.PERMANENT_EXP_TIME
                ? 0 : (long) Math.ceil((expiry - now) / (double) MILLIS_PER_DAY);
    }

    public static double usedFlowPercent(User user) {
        Long flow = user.getFlow();
        if (flow == null || flow <= 0 || flow == User.UNLIMITED_TRAFFIC_GB) {
            return 0;
        }
        return usedFlowBytes(user) / (flow * (double) User.BYTES_PER_GB) * 100.0;
    }

    private static double usedFlowBytes(User user) {
        return (double) Objects.requireNonNullElse(user.getInFlow(), 0L)
                + Objects.requireNonNullElse(user.getOutFlow(), 0L);
    }

    public int getExpiryReminderDays() {
        String value = getConfigValue("telegram_expiry_reminder_days");
        try {
            int days = value == null ? 0 : Integer.parseInt(value.trim());
            return days > 0 ? days : DEFAULT_EXPIRY_REMINDER_DAYS;
        } catch (NumberFormatException e) {
            return DEFAULT_EXPIRY_REMINDER_DAYS;
        }
    }

    public double getFlowReminderThreshold() {
        String value = getConfigValue("telegram_flow_reminder_percent");
        try {
            double percent = value == null ? 0 : Double.parseDouble(value.trim());
            return percent > 0 && percent <= 100 ? percent : DEFAULT_FLOW_ALERT_PERCENT;
        } catch (NumberFormatException e) {
            return DEFAULT_FLOW_ALERT_PERCENT;
        }
    }

    private boolean isCurrentRecipient(User user, String chatId) {
        return user != null && !User.disabledByAdmin(user) && !isBlank(chatId)
                && Objects.equals(chatId, user.getTelegramChatId());
    }

    private List<Long> deviceGroupsOf(Long nodeId) {
        return deviceGroupService.list(new QueryWrapper<DeviceGroup>().eq("node_id", nodeId)).stream()
                .map(DeviceGroup::getId).collect(Collectors.toList());
    }

    private String buildDeviceMessage(TelegramLanguage lang, boolean online, List<User> users, String body) {
        String title = lang.text(online ? "设备恢复在线" : "设备离线");
        if (users.stream().anyMatch(user -> Integer.valueOf(0).equals(user.getRoleId()))) {
            title = (online ? EMOJI_GREEN_CIRCLE : EMOJI_RED_CIRCLE) + " [" + lang.text("管理员通知") + "] " + title;
        }
        return buildMessage(lang, title, users, body);
    }

    /**
     * 自动续费成功通知
     */
    public void notifyRenewSuccess(User user, BigDecimal amount) {
        try {
            if (user == null || isBlank(user.getTelegramChatId())) return;
            if (!isNotifyEnabled(user.getNotifyRenewMode())) return;
            if (!isTelegramEnabled() || isBlank(getConfigValue("telegram_bot_token"))) return;
            TelegramLanguage lang = notificationLanguage(user);
            Map<String, String> vars = new LinkedHashMap<>();
            vars.put("amount", escapeHtml(amount.toPlainString()));
            String text = buildMessage(lang, lang.text("自动续费成功"), user, render(lang, "telegram_tpl_renew_success", DEFAULT_TPL_RENEW_SUCCESS, vars));
            sendWithRetry(user.getId(), user.getTelegramChatId(), text, "RENEW_SUCCESS");
        } catch (Exception e) {
            log.warn("发送自动续费成功通知失败: {}", e.getMessage());
        }
    }

    /**
     * 自动续费失败通知
     */
    public void notifyRenewFailed(User user, String reason) {
        try {
            if (user == null || isBlank(user.getTelegramChatId())) return;
            if (!isNotifyEnabled(user.getNotifyRenewMode())) return;
            if (!isTelegramEnabled() || isBlank(getConfigValue("telegram_bot_token"))) return;
            TelegramLanguage lang = notificationLanguage(user);
            Map<String, String> vars = new LinkedHashMap<>();
            vars.put("reason", escapeHtml(lang.text(isBlank(reason) ? "未知错误" : reason)));
            String text = buildMessage(lang, lang.text("自动续费失败"), user, render(lang, "telegram_tpl_renew_failed", DEFAULT_TPL_RENEW_FAILED, vars));
            sendWithRetry(user.getId(), user.getTelegramChatId(), text, "RENEW_FAILED");
        } catch (Exception e) {
            log.warn("发送自动续费失败通知失败: {}", e.getMessage());
        }
    }

    /**
     * 套餐即将到期提醒
     */
    public boolean notifyExpiryReminder(User user, long diffDays) {
        try {
            if (user == null || isBlank(user.getTelegramChatId())) return false;
            if (!isNotifyEnabled(user.getNotifyExpiryMode())) return false;
            if (!isTelegramEnabled() || isBlank(getConfigValue("telegram_bot_token"))) return false;
            return sendWithRetry(user.getId(), user.getTelegramChatId(), expiryReminderText(user, diffDays), "EXPIRY_REMINDER");
        } catch (Exception e) {
            log.warn("发送到期提醒失败: {}", e.getMessage());
        }
        return false;
    }

    /**
     * 流量即将用尽提醒
     */
    public boolean notifyFlowReminder(User user, double usedPercent) {
        try {
            if (user == null || isBlank(user.getTelegramChatId())) return false;
            if (!isNotifyEnabled(user.getNotifyFlowMode())) return false;
            if (!isTelegramEnabled() || isBlank(getConfigValue("telegram_bot_token"))) return false;
            return sendWithRetry(user.getId(), user.getTelegramChatId(), flowReminderText(user, usedPercent), "FLOW_REMINDER");
        } catch (Exception e) {
            log.warn("发送流量提醒失败: {}", e.getMessage());
        }
        return false;
    }

    private String expiryReminderText(User user, long days) {
        TelegramLanguage lang = notificationLanguage(user);
        String defaultTemplate = lang == TelegramLanguage.ENGLISH && days == 1
                ? "Your plan expires in {days} day. Please renew before it expires."
                : DEFAULT_TPL_EXPIRY_REMINDER;
        String body = render(lang, "telegram_tpl_expiry_reminder", defaultTemplate,
                Map.of("days", String.valueOf(Math.max(days, 0))));
        return buildMessage(lang, lang.text("套餐到期提醒"), user, body);
    }

    private String flowReminderText(User user, double percent) {
        TelegramLanguage lang = notificationLanguage(user);
        String body = render(lang, "telegram_tpl_flow_reminder", DEFAULT_TPL_FLOW_REMINDER,
                Map.of("percent", String.format("%.0f", percent)));
        long rules = forwardMapper.selectCount(new QueryWrapper<Forward>().eq("user_id", user.getId()));
        String ruleLimit = Objects.equals(user.getNum(), User.UNLIMITED_RULES)
                ? lang.text("不限") : Objects.toString(user.getNum(), lang.text("未知"));
        String usage = String.format(Locale.ROOT, "\n%s%.2f GiB / %d GiB\n%s%d / %s",
                lang.text("已用流量："), usedFlowBytes(user) / User.BYTES_PER_GB, user.getFlow(), lang.text("规则数："), rules, ruleLimit);
        return buildMessage(lang, lang.text("流量提醒"), user, body + usage);
    }

    /**
     * 管理员在站点设置中发送的测试消息（同步返回结果，不走重试队列）
     */
    public boolean sendTestMessage(User user) {
        if (user == null || isBlank(user.getTelegramChatId())) return false;
        String token = getConfigValue("telegram_bot_token");
        if (isBlank(token)) return false;
        TelegramLanguage lang = notificationLanguage(user);
        String text = buildMessage(lang, lang.text("测试消息"), user, lang.text("这是一条测试消息，收到即代表 Telegram 通知配置正常。"));
        boolean ok = TelegramBotUtil.sendMessage(token, user.getTelegramChatId(), text, PARSE_MODE_HTML);
        telegramSendLogService.record(user.getId(), user.getTelegramChatId(), "TEST", text, ok, ok ? null : "发送失败");
        return ok;
    }

    /**
     * 白名单模式：命中所选设备组才通知；黑名单模式：命中所选设备组则不通知，其余都通知；
     * 全部接收模式：不看设备组，任何设备上下线都通知
     */
    private boolean canSeeNode(User user, Long nodeId) {
        if (Integer.valueOf(0).equals(user.getRoleId())) {
            return true;
        }
        try {
            return nodeService.getVisibleNodeIds(user.getId().intValue()).contains(nodeId);
        } catch (Exception e) {
            log.warn("查询用户 {} 可见节点失败: {}", user.getId(), e.getMessage());
            return false;
        }
    }

    private boolean shouldNotifyDevice(User user, List<Long> deviceGroupIds) {
        Integer mode = user.getNotifyDeviceMode();
        if (mode == null || mode == 0) return false;
        if (mode == 3) return true;
        List<Long> scopeIds = parseIds(user.getNotifyDeviceGroups());
        boolean intersects = deviceGroupIds.stream().anyMatch(scopeIds::contains);
        if (mode == 1) return intersects;
        if (mode == 2) return !intersects;
        return false;
    }

    /**
     * 自动续费/到期/流量这三类提醒的开关字段迁移前默认全部开启（保持"绑定即必发"的既有行为），
     * 数据库列本身也是 NOT NULL DEFAULT 1，这里的 null 判断只是兜底防御
     */
    private boolean isNotifyEnabled(Integer mode) {
        return mode == null || mode == 1;
    }

    private List<Long> parseIds(String json) {
        if (isBlank(json)) return Collections.emptyList();
        try {
            return JSON.parseArray(json, Long.class);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /**
     * 渲染消息正文模板：优先使用管理员在推送设置页配置的自定义模板（configKey），未配置时使用默认模板；
     * 模板占位符格式为 {key}，逐一替换为 vars 中对应的值（值需调用方自行转义）
     */
    private String render(TelegramLanguage lang, String configKey, String defaultTemplate, Map<String, String> vars) {
        String tpl = getConfigValue(configKey);
        if (isBlank(tpl)) tpl = lang.text(defaultTemplate);
        String result = tpl;
        for (Map.Entry<String, String> entry : vars.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }

    /**
     * 拼装最终发送的 HTML 消息：粗体标题（代码固定，除管理员设备上下线通知外为纯文本）+ 空行 + 正文。
     * 这个 Telegram 关联了多个账号时，标题下方再加账号名，否则分不清是哪个账号的通知；只关联一个账号时不需要。
     * 账号名由代码统一添加，不依赖管理员自定义的模板
     */
    private String buildMessage(TelegramLanguage lang, String title, User user, String body) {
        return buildMessage(lang, title, Collections.singletonList(user), body);
    }

    private String buildMessage(TelegramLanguage lang, String title, List<User> users, String body) {
        String heading = "<b>" + escapeHtml(title) + "</b>";
        long boundAccounts = userService.count(new QueryWrapper<User>().eq("telegram_chat_id", users.get(0).getTelegramChatId()));
        if (boundAccounts <= 1) {
            return heading + "\n\n" + body;
        }
        String accounts = users.stream().map(user -> escapeHtml(user.getUser())).distinct().collect(Collectors.joining(lang.text("、")));
        return heading + "\n" + lang.text("账号：") + accounts + "\n\n" + body;
    }

    /**
     * Telegram HTML parse_mode 要求转义 &lt;、&gt;、&amp;，否则消息中若包含这些字符会导致发送失败
     */
    private String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * Telegram 通知每次都先登记进通用任务队列（task_type=TELEGRAM_NOTIFY），再由队列异步立即执行发送，
     * 发送失败则留在队列里由定时兜底扫描自动重试；发送记录由 TelegramNotifyTaskHandler 在每次发送尝试后写入。
     * 不阻塞/不影响当前调用方的主流程
     */
    private boolean sendWithRetry(Long userId, String chatId, String text, String type) {
        return sendWithRetry(userId, chatId, text, type, new JSONObject());
    }

    private boolean sendWithRetry(Long userId, String chatId, String text, String type, JSONObject payload) {
        Long queueId;
        try {
            payload.put("userId", userId);
            payload.put("type", type);
            payload.put("chatId", chatId);
            payload.put("text", text);
            payload.put("parseMode", PARSE_MODE_HTML);
            payload.put("summary", "Telegram 通知：" + (text.length() > 40 ? text.substring(0, 40) + "..." : text));
            queueId = taskQueueService.enqueue("TELEGRAM_NOTIFY", null, payload.toJSONString(), Collections.emptyList(), null);
        } catch (Exception e) {
            log.warn("登记 Telegram 通知任务失败: {}", e.getMessage());
            return false;
        }
        if (queueId == null) {
            return false;
        }
        try {
            taskQueueService.dispatch(queueId);
        } catch (RuntimeException e) {
            log.warn("Telegram 通知已入队，等待定时任务执行: {}", e.getMessage());
        }
        return true;
    }

    public boolean isTelegramEnabled() {
        return "true".equals(getConfigValue("telegram_enabled"));
    }

    private static TelegramLanguage notificationLanguage(User user) {
        return TelegramLanguage.from(user.getPanelLanguage());
    }

    private String getConfigValue(String name) {
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        return config != null ? config.getValue() : null;
    }

    private boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }
}
