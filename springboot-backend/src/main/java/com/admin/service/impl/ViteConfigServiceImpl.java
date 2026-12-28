package com.admin.service.impl;

import com.admin.entity.ViteConfig;
import com.admin.entity.Order;
import com.admin.mapper.OrderMapper;
import com.admin.mapper.UserMapper;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.MenuPermission;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONException;
import com.admin.mapper.ViteConfigMapper;
import com.admin.service.ViteConfigService;
import com.admin.common.lang.R;
import com.admin.common.interceptor.JwtInterceptor;
import com.admin.entity.User;
import com.admin.common.utils.TelegramBotUtil;
import com.admin.common.utils.WebSocketServer;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * <p>
 *  网站配置服务实现类
 * </p>
 *
 * @author QAQ
 * @since 2025-07-24
 */
@Service
public class ViteConfigServiceImpl extends ServiceImpl<ViteConfigMapper, ViteConfig> implements ViteConfigService {

    // ========== 常量定义 ==========
    
    /** 成功响应消息 */
    private static final String SUCCESS_UPDATE_MSG = "配置更新成功";
    
    /** 错误响应消息 */
    private static final String ERROR_UPDATE_MSG = "配置更新失败";
    private static final String ERROR_CONFIG_NOT_FOUND = "配置不存在";
    private static final String ERROR_CONFIG_NAME_REQUIRED = "配置名称不能为空";
    private static final String TELEGRAM_WEBHOOK_PATH = "/api/v1/telegram/webhook/";
    private static final ObjectReader PAYMENT_JSON = new ObjectMapper().reader()
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final BigDecimal MAXIMUM_RECHARGE_AMOUNT = new BigDecimal("99999999.99");
    private static final Set<String> PUBLIC_PAYMENT_FIELDS = Set.of("id", "name", "type", "enabled", "payTypes", "feeRate");

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private UserMapper userMapper;

    // ========== 公共接口实现 ==========

    /**
     * 获取所有网站配置
     * 
     * @return 包含所有配置的Map
     */
    @Override
    public R getConfigs() {
        List<ViteConfig> configList = this.list();
        Map<String, String> configMap = new HashMap<>();
        
        User admin = currentConfigAdmin();
        for (ViteConfig config : configList) {
            String name = config.getName();
            if (canReadPrivateConfig(admin, name)) {
                configMap.put(name, config.getValue());
            } else if (!isSecretConfig(name)) {
                configMap.put(name, publicValue(name, config.getValue()));
            }
        }
        
        return R.ok(configMap);
    }

    /**
     * 根据配置名称获取配置值
     * 
     * @param name 配置名称
     * @return 配置响应对象
     */
    @Override
    public R getConfigByName(String name) {
        if (!StringUtils.hasText(name)) {
            return R.err(ERROR_CONFIG_NAME_REQUIRED);
        }

        QueryWrapper<ViteConfig> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("name", name);
        ViteConfig config = this.getOne(queryWrapper);
        boolean privateAccess = config != null && canReadPrivateConfig(currentConfigAdmin(), config.getName());

        if (config == null || (isSecretConfig(config.getName()) && !privateAccess)) {
            return R.err(ERROR_CONFIG_NOT_FOUND);
        }

        if (!privateAccess) {
            config.setValue(publicValue(config.getName(), config.getValue()));
        }
        return R.ok(config);
    }

    /**
     * 批量更新网站配置
     * 
     * @param configMap 配置Map
     * @return 更新结果响应
     */
    @Override
    public synchronized R updateConfigs(Map<String, String> configMap) {
        if (configMap == null || configMap.isEmpty()) {
            return R.err("配置数据不能为空");
        }

        for (String key : java.util.List.of("invite_enabled", "invite_recurring_commission", "invite_require_telegram")) {
            if (configMap.containsKey(key) && !("true".equals(configMap.get(key)) || "false".equals(configMap.get(key)))) {
                return R.err("邀请设置开关必须为 true 或 false");
            }
        }
        if (configMap.containsKey("invite_register_policy")
                && !java.util.Arrays.asList("disabled", "optional", "required").contains(configMap.get("invite_register_policy"))) {
            return R.err("邀请注册策略无效");
        }
        if (configMap.containsKey("invite_commission_percent")) {
            String percent = configMap.get("invite_commission_percent");
            if (percent == null || !percent.matches("[0-9]{1,3}(?:[.][0-9]{1,2})?")
                    || new BigDecimal(percent).compareTo(BigDecimal.valueOf(100)) > 0) {
                return R.err("返佣比例须在 0 至 100 之间，最多两位小数");
            }
        }
        String reminderError = validateTelegramReminderSettings(configMap);
        if (reminderError != null) {
            return R.err(reminderError);
        }
        String paymentError = validatePaymentSettings(configMap);
        if (paymentError != null) {
            return R.err(paymentError);
        }

        try {
            R result = transactionTemplate.execute(status -> {
                String paymentKey = RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS;
                if (configMap.containsKey(paymentKey)) {
                    R payment = validatePaymentChannelChanges(configText(configMap.get(paymentKey)));
                    if (payment.getCode() != 0) {
                        status.setRollbackOnly();
                        return payment;
                    }
                }
                boolean telegramChanged = configMap.containsKey("telegram_bot_token")
                        || configMap.containsKey("telegram_webhook_url")
                        || "true".equals(configMap.get("telegram_enabled"));
                String previousToken = telegramChanged ? configText(getConfigValueInternal("telegram_bot_token")) : "";
                String previousUrl = telegramChanged ? configText(getConfigValueInternal("telegram_webhook_url")) : "";
                for (Map.Entry<String, String> entry : configMap.entrySet()) {
                    if (StringUtils.hasText(entry.getKey())) {
                        updateOrCreateConfig(entry.getKey(), configText(entry.getValue()));
                    }
                }
                if (configMap.containsKey("invite_register_policy")) {
                    updateOrCreateConfig("invite_enabled", String.valueOf(!"disabled".equals(configMap.get("invite_register_policy"))));
                }
                if (("true".equals(configMap.get("invite_require_telegram"))
                        || "false".equals(configMap.get("telegram_enabled"))
                        || (configMap.containsKey("telegram_bot_token") && !StringUtils.hasText(configMap.get("telegram_bot_token"))))
                        && "true".equals(getConfigValueInternal("invite_require_telegram"))
                        && (!"true".equals(getConfigValueInternal("telegram_enabled"))
                        || !StringUtils.hasText(getConfigValueInternal("telegram_bot_token")))) {
                    status.setRollbackOnly();
                    return R.err("强制验证需要可用的 Telegram 机器人；请先启用机器人，或关闭邀请注册的 Telegram 验证");
                }
                if (telegramChanged) {
                    R telegram = applyTelegramChannel(configMap, previousToken, previousUrl);
                    if (telegram.getCode() != 0) {
                        status.setRollbackOnly();
                        return telegram;
                    }
                }
                return R.ok(SUCCESS_UPDATE_MSG);
            });
            boolean graceChanged = configMap.containsKey("device_offline_grace_enabled")
                    || configMap.containsKey("device_offline_grace_seconds");
            if (result.getCode() == 0 && (graceChanged || configMap.containsKey("device_offline_retain_enabled")
                    || configMap.containsKey("device_offline_retain_seconds"))) {
                WebSocketServer.offlineConfigChangedAfterCommit(graceChanged);
            }
            return result;
        } catch (Exception e) {
            return R.err(ERROR_UPDATE_MSG + ": " + e.getMessage());
        }
    }

    private static String validatePaymentSettings(Map<String, String> settings) {
        String minimum = configText(settings.get(RechargeServiceImpl.CONFIG_PAYMENT_MIN_AMOUNT)).trim();
        if (!minimum.isEmpty() && (!minimum.matches("[0-9]+(?:\\.[0-9]{1,2})?")
                || new BigDecimal(minimum).compareTo(MAXIMUM_RECHARGE_AMOUNT) > 0)) {
            return "最小充值金额须在 0 至 99999999.99 元之间，最多两位小数";
        }

        String json = settings.get(RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS);
        if (!StringUtils.hasText(json)) {
            return null;
        }
        String invalidJson = "支付渠道配置必须是有效的 JSON 数组";
        try {
            JsonNode channels = PAYMENT_JSON.readTree(json);
            if (!channels.isArray()) {
                return invalidJson;
            }
            var ids = new HashSet<String>();
            for (JsonNode channel : channels) {
                JsonNode id = channel.path("id");
                JsonNode name = channel.path("name");
                JsonNode config = channel.path("config");
                JsonNode payTypes = channel.path("payTypes");
                if (!channel.isObject() || !id.isTextual() || !StringUtils.hasText(id.textValue())
                        || id.textValue().length() > 64
                        || !channel.path("type").isTextual() || !StringUtils.hasText(channel.path("type").textValue())
                        || !channel.path("enabled").isBoolean()
                        || (!config.isMissingNode() && !config.isNull() && !config.isObject())
                        || (!payTypes.isMissingNode() && !payTypes.isNull() && !payTypes.isArray())) {
                    return "支付渠道配置格式有误";
                }
                if (!ids.add(id.textValue())) {
                    return "支付渠道 ID 不能重复";
                }
                boolean epay = RechargeServiceImpl.TYPE_EPAY.equals(channel.path("type").textValue());
                if (RechargeServiceImpl.TYPE_TOKENPAY.equals(channel.path("type").textValue())
                        && RechargeServiceImpl.exceedsPayTypeLength(config.path("currency").asText())) {
                    return "TokenPay 币种不能超过 " + RechargeServiceImpl.MAX_PAY_TYPE_LENGTH + " 个字符";
                }
                if (epay && payTypes.size() > 1) {
                    return "每个易支付渠道只能设置一种付款方式";
                }
                if (!name.isTextual() || !StringUtils.hasText(name.textValue())) {
                    return "请填写渠道名称";
                }
                String channelName = name.textValue();
                if (channelName.codePointCount(0, channelName.length()) > 100) {
                    return "渠道名称不能超过 100 个字符";
                }
                JSONObject credentials = new JSONObject();
                var fields = config.fields();
                while (fields.hasNext()) {
                    var field = fields.next();
                    if (field.getValue().isContainerNode()) return "支付渠道的配置字段格式有误";
                    credentials.put(field.getKey(), field.getValue().asText(null));
                }
                if (channel.path("enabled").asBoolean() && !RechargeServiceImpl.isConfigComplete(
                        channel.path("type").textValue(), credentials)) {
                    return "请完善支付渠道「" + channelName + "」的配置后再启用";
                }
                for (JsonNode payType : payTypes) {
                    if (!payType.isTextual()) {
                        return "支付渠道的付款方式格式有误";
                    }
                    if (epay && RechargeServiceImpl.exceedsPayTypeLength(payType.textValue())) {
                        return "付款方式值不能超过 " + RechargeServiceImpl.MAX_PAY_TYPE_LENGTH + " 个字符";
                    }
                }
            }
        } catch (JsonProcessingException e) {
            return invalidJson;
        }
        return null;
    }

    private static String validateTelegramReminderSettings(Map<String, String> configMap) {
        String language = configMap.get("telegram_notification_language");
        if (language != null && !java.util.Set.of("zh-CN", "zh-TW", "en").contains(language)) {
            return "不支持的通知语言";
        }
        String hour = configMap.get("telegram_reminder_hour");
        if (StringUtils.hasText(hour) && !isIntegerInRange(hour, 0, 23)) {
            return "每日推送时间必须是 0 到 23 的整数";
        }
        String days = configMap.get("telegram_expiry_reminder_days");
        if (StringUtils.hasText(days) && !isIntegerInRange(days, 1, Integer.MAX_VALUE)) {
            return "到期提醒阈值必须是大于 0 的整数";
        }
        String percent = configMap.get("telegram_flow_reminder_percent");
        if (StringUtils.hasText(percent)) {
            try {
                double value = Double.parseDouble(percent.trim());
                if (value > 0 && value <= 100) {
                    return null;
                }
            } catch (NumberFormatException ignored) {
                // 与超出范围的数值共用错误提示。
            }
            return "流量提醒阈值必须大于 0 且不超过 100";
        }
        return null;
    }

    private static boolean isIntegerInRange(String text, int min, int max) {
        try {
            int value = Integer.parseInt(text.trim());
            return value >= min && value <= max;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private R validatePaymentChannelChanges(String updated) {
        // Checkout takes a shared lock on the same row through the order insert.
        ViteConfig current = this.getOne(new QueryWrapper<ViteConfig>()
                .eq("name", RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS).last("FOR UPDATE"));
        if (current == null || !StringUtils.hasText(current.getValue()) || current.getValue().equals(updated)) {
            return R.ok();
        }
        JSONArray previous;
        try {
            previous = JSONArray.parseArray(current.getValue());
        } catch (JSONException invalidPrevious) {
            // 损坏的旧 JSON 无法用于下单，允许管理员保存新配置来恢复。
            return R.ok();
        }
        if (previous == null || previous.isEmpty()) {
            return R.ok();
        }
        for (int i = 0; i < previous.size(); i++) {
            if (!(previous.get(i) instanceof JSONObject before)) {
                continue;
            }
            String id = before.getString("id");
            if (!StringUtils.hasText(id) || !RechargeServiceImpl.SUPPORTED_TYPES.contains(before.getString("type"))) {
                continue;
            }
            try {
                before.getJSONObject("config");
            } catch (JSONException | ClassCastException invalidPreviousChannel) {
                // 旧渠道的凭证不是对象，无法用于支付验证。
                continue;
            }
            JSONObject after = RechargeServiceImpl.findChannel(updated, id);
            if (keepsPaymentVerification(before, after)) {
                continue;
            }
            List<Order> pending = orderMapper.selectList(new QueryWrapper<Order>().select("id")
                    .eq("channel_id", id).eq("type", RechargeServiceImpl.ORDER_TYPE_RECHARGE)
                    .eq("order_status", RechargeServiceImpl.ORDER_STATUS_PENDING).last("LIMIT 1 FOR UPDATE"));
            if (!pending.isEmpty()) {
                return R.err("支付渠道「" + before.getString("name")
                        + "」仍有待付款订单。可以先停用该渠道，待订单处理完毕后再删除或修改验证资料。");
            }
            // Older cancelled orders can still receive a valid late callback after the channel is retired.
            orderMapper.update(null, new UpdateWrapper<Order>()
                    .eq("channel_id", id).eq("type", RechargeServiceImpl.ORDER_TYPE_RECHARGE)
                    .eq("order_status", RechargeServiceImpl.ORDER_STATUS_CANCELLED).isNull("payment_verification")
                    .set("payment_verification", RechargeServiceImpl.paymentVerification(before)));
        }
        return R.ok();
    }

    static boolean keepsPaymentVerification(JSONObject before, JSONObject after) {
        if (after == null || !java.util.Objects.equals(before.getString("type"), after.getString("type"))) {
            return false;
        }
        JSONObject oldConfig = before.getJSONObject("config");
        JSONObject newConfig = after.getJSONObject("config");
        if (oldConfig == null || newConfig == null) {
            return oldConfig == newConfig;
        }
        for (String field : List.of("secret", "pid", "publicKey", "apiV3Key", "appId")) {
            if (!java.util.Objects.equals(oldConfig.getString(field), newConfig.getString(field))) {
                return false;
            }
        }
        return true;
    }

    /** 站点设置里演示账号能改的配置项，其余（注册、验证码、流量重置、日志保留、Looking Glass 隐藏 IP 等）改了影响真实用户且恢复不了后果 */
    private static final java.util.Set<String> DEMO_SITE_CONFIGS = new java.util.HashSet<>(java.util.Arrays.asList(
            "app_name", "site_announcement", "theme_policy", "transparent_theme_landscape_url",
            "transparent_theme_portrait_url", "diagnosis_ping_count", "diagnosis_detail_ping_count"));

    /** 配置项是否在已分配区域内。推送通知里的 Bot 开关和密钥不开放，只开放消息模板、提醒阈值和离线设置 */
    static boolean isDemoEditable(String name, java.util.Set<String> areas) {
        if (areas.contains(com.admin.common.utils.DemoArea.SITE.getCode()) && DEMO_SITE_CONFIGS.contains(name)) {
            return true;
        }
        return areas.contains(com.admin.common.utils.DemoArea.PUSH.getCode()) && name != null
                && (name.startsWith("telegram_tpl_") || name.startsWith("device_offline_")
                || name.equals("telegram_expiry_reminder_days") || name.equals("telegram_flow_reminder_percent")
                || name.equals("telegram_notification_language") || name.equals("telegram_reminder_hour"));
    }

    @Override
    public R updateConfigsAsDemo(Map<String, String> configMap, java.util.Set<String> areas) {
        if (configMap == null || configMap.isEmpty()) {
            return R.err("配置数据不能为空");
        }
        Map<String, String> current = new HashMap<>();
        for (ViteConfig config : this.list()) {
            current.put(config.getName(), publicValue(config.getName(), config.getValue()));
        }
        Map<String, String> allowed = new HashMap<>();
        for (Map.Entry<String, String> entry : configMap.entrySet()) {
            String value = entry.getValue();
            // 页面一次提交整个分组：打码内容和没有改动的配置项跳过，真正改了不允许的配置项才拒绝
            if (value != null && value.contains(com.admin.common.utils.DemoDataMasker.MASK)) {
                continue;
            }
            if (isDemoEditable(entry.getKey(), areas)) {
                allowed.put(entry.getKey(), value);
            } else if (!java.util.Objects.equals(emptyToNull(value), emptyToNull(current.get(entry.getKey())))) {
                return R.err(403, "禁止编辑");
            }
        }
        return allowed.isEmpty() ? R.ok(SUCCESS_UPDATE_MSG) : updateConfigs(allowed);
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static String configText(String value) {
        return value == null ? "" : value;
    }

    // ========== 私有辅助方法 ==========

    /** 只有真管理员能读取的配置：服务端密钥、Bot Token、Webhook 地址（路径里带 Token） */
    static boolean isSecretConfig(String name) {
        if (name == null) return false;
        String key = name.trim().toLowerCase(Locale.ROOT);
        return key.contains("secret") || key.contains("token") || key.equals("telegram_webhook_url");
    }

    /**
     * 其他人看到的配置值。支付渠道配置是公开的（商城页要列出可用渠道），但每个渠道的 config
     * 里有接口地址、商户号和密钥，要去掉；解析不了时按没有渠道处理，不能把原文返回出去
     */
    static String publicValue(String name, String value) {
        if (name == null || !RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS.equalsIgnoreCase(name.trim())) {
            return value;
        }
        try {
            com.alibaba.fastjson2.JSONArray channels = com.alibaba.fastjson2.JSON.parseArray(value);
            if (channels == null) {
                return "[]";
            }
            for (int i = 0; i < channels.size(); i++) {
                com.alibaba.fastjson2.JSONObject channel = channels.getJSONObject(i);
                com.alibaba.fastjson2.JSONObject config = channel.getJSONObject("config");
                if (channel.getBooleanValue("enabled") && !RechargeServiceImpl.isConfigComplete(
                        channel.getString("type"), config == null ? null : new com.alibaba.fastjson.JSONObject(config))) {
                    channel.put("enabled", false);
                }
                // 保留展示用字段与费率，避免手工 JSON 中的额外字段带出凭证。
                Object feeRate = config == null ? null : config.get("feeRate");
                channel.keySet().retainAll(PUBLIC_PAYMENT_FIELDS);
                if (feeRate != null) {
                    channel.put("feeRate", feeRate);
                }
            }
            return channels.toJSONString();
        } catch (Exception e) {
            return "[]";
        }
    }

    private static boolean canReadPrivateConfig(User admin, String name) {
        return admin != null && MenuPermission.allowsConfigKey(admin.getMenuPermissions(), name);
    }

    /** 公开的配置读接口也需要为管理员的私有数据核对会话、账号状态和角色。 */
    private User currentConfigAdmin() {
        try {
            javax.servlet.http.HttpServletRequest request = com.admin.common.utils.HttpContextUtils.getHttpServletRequest();
            if (request.getAttribute(com.admin.common.interceptor.ReadOnlyInterceptor.CONFIG_SECRETS_HIDDEN_ATTRIBUTE) != null) {
                return null;
            }
            String token = request.getHeader("Authorization");
            if (token == null || !JwtUtil.validateToken(token)
                    || !Integer.valueOf(0).equals(JwtUtil.getRoleIdFromToken(token)) || JwtUtil.isDemoToken(token)) {
                return null;
            }
            User user = request.getAttribute(JwtInterceptor.AUTHENTICATED_USER) instanceof User authenticated
                    ? authenticated : userMapper.selectById(JwtUtil.getUserIdFromToken(token));
            return JwtUtil.matchesSession(token, user)
                    && Integer.valueOf(0).equals(user.getRoleId())
                    && !Integer.valueOf(1).equals(user.getDemoMode())
                    && !User.disabledByAdmin(user) ? user : null;
        } catch (Exception e) {
            return null;
        }
    }


    /**
     * 更新或创建配置项
     * 如果配置存在则更新，不存在则创建
     */
    private void updateOrCreateConfig(String name, String value) {
        QueryWrapper<ViteConfig> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("name", name);
        ViteConfig existingConfig = this.getOne(queryWrapper);

        ViteConfig config = existingConfig != null ? existingConfig : new ViteConfig();
        if (existingConfig != null && java.util.Objects.equals(config.getValue(), value)) {
            return;
        }
        config.setName(name);
        config.setValue(value);
        config.setTime(System.currentTimeMillis());
        if (!(existingConfig != null ? this.updateById(config) : this.save(config))) {
            throw new IllegalStateException("无法保存配置项 " + name);
        }
    }

    private R applyTelegramChannel(Map<String, String> changes, String previousToken, String previousUrl) {
        String token = configText(changes.getOrDefault("telegram_bot_token", previousToken));
        String url = configText(changes.getOrDefault("telegram_webhook_url", previousUrl));
        if ("false".equals(changes.get("telegram_enabled")) && token.equals(previousToken) && url.equals(previousUrl)) {
            return R.ok();
        }
        if (token.isEmpty() && (!url.isEmpty() || "true".equals(changes.get("telegram_enabled")))) {
            return R.err("请先填写 Telegram Bot Token");
        }
        if (!token.equals(previousToken)) {
            String username = token.isEmpty() ? "" : TelegramBotUtil.getMe(token);
            if (username == null) {
                return R.err("Telegram Bot Token 验证失败，请检查配置后重试");
            }
            updateOrCreateConfig("telegram_bot_username", username);
        }

        // Telegram 确认后才提交配置；Webhook 失败时保留原设置与接收方式。
        if (!url.isEmpty()) {
            String webhookUrl;
            try {
                webhookUrl = webhookUrlForToken(url, token);
            } catch (IllegalArgumentException e) {
                return R.err("Telegram Webhook URL 格式不正确");
            }
            if (!webhookUrl.equals(url)) {
                updateOrCreateConfig("telegram_webhook_url", webhookUrl);
            }
            return TelegramBotUtil.setWebhook(token, webhookUrl) ? R.ok() : R.err("Telegram Webhook 注册失败，原配置已保留");
        }
        String pollingToken = token.isEmpty() && !previousUrl.isEmpty() ? previousToken : token;
        return pollingToken.isEmpty() || TelegramBotUtil.deleteWebhook(pollingToken)
                ? R.ok() : R.err("Telegram Webhook 取消失败，原配置已保留");
    }

    static String webhookUrlForToken(String url, String token) {
        URI uri = URI.create(url);
        String path = uri.getRawPath();
        int endpoint = path == null ? -1 : path.lastIndexOf(TELEGRAM_WEBHOOK_PATH);
        if (endpoint < 0) {
            return url;
        }
        int tokenStart = endpoint + TELEGRAM_WEBHOOK_PATH.length();
        if (path.indexOf('/', tokenStart) >= 0) {
            return url;
        }

        String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        String fragment = uri.getRawFragment() == null ? "" : "#" + uri.getRawFragment();
        int pathStart = url.length() - query.length() - fragment.length() - path.length();
        return url.substring(0, pathStart + tokenStart) + token + query + fragment;
    }

    private String getConfigValueInternal(String name) {
        ViteConfig config = this.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        return config != null ? config.getValue() : null;
    }

}
