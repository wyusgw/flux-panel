package com.admin.service.impl.task;

import com.admin.common.lang.R;
import com.admin.common.utils.NotificationUtil;
import com.admin.common.utils.TelegramBotUtil;
import com.admin.entity.TaskQueue;
import com.admin.entity.ViteConfig;
import com.admin.service.TaskHandler;
import com.admin.service.TelegramSendLogService;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * <p>
 * 任务队列的「Telegram 通知发送」处理器：NotificationUtil 发送通知失败时登记的任务，
 * 由此处理器在重试前确认接收账号仍有权限。设备通知还提供节点和接收账号列表。
 * </p>
 *
 * @author QAQ
 * @since 2026-09-24
 */
@Component
public class TelegramNotifyTaskHandler implements TaskHandler {

    @Resource
    @Lazy
    private ViteConfigService viteConfigService;

    @Resource
    @Lazy
    private TelegramSendLogService telegramSendLogService;

    @Resource
    @Lazy
    private NotificationUtil notificationUtil;

    @Override
    public String getTaskType() {
        return "TELEGRAM_NOTIFY";
    }

    @Override
    public String getLabel() {
        return "Telegram 通知发送";
    }

    @Override
    public R handle(TaskQueue task) {
        ViteConfig enabled = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "telegram_enabled"));
        if (enabled == null || !"true".equals(enabled.getValue())) {
            return R.ok("Telegram Bot 已禁用，跳过发送");
        }
        JSONObject payload = JSONObject.parseObject(task.getPayload());
        String chatId = payload != null ? payload.getString("chatId") : null;
        String parseMode = payload != null ? payload.getString("parseMode") : null;
        if (chatId == null || payload.getString("text") == null) {
            return R.err("任务数据缺少 chatId/text");
        }
        NotificationUtil.QueuedMessage message = notificationUtil.prepareQueuedMessage(payload);
        if (message == null) {
            return R.ok("通知接收资格已失效，跳过发送");
        }
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "telegram_bot_token"));
        String token = config != null ? config.getValue() : null;
        if (token == null || token.isEmpty()) {
            return R.err("Telegram Bot Token 未配置");
        }
        boolean ok = TelegramBotUtil.sendMessage(token, chatId, message.text(), parseMode);
        String type = payload.getString("type");
        if (type != null) {
            telegramSendLogService.record(message.userId(), chatId, type, message.text(), ok, ok ? null : "发送失败，等待队列重试");
        }
        return ok ? R.ok() : R.err("Telegram 消息发送失败");
    }
}
