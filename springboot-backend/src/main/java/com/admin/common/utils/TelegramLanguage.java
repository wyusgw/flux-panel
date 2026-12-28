package com.admin.common.utils;

import java.util.Map;

public enum TelegramLanguage {
    SIMPLIFIED("zh-CN"), TRADITIONAL("zh-TW"), ENGLISH("en");

    final String code;

    TelegramLanguage(String code) {
        this.code = code;
    }

    public static TelegramLanguage from(String code) {
        if ("en".equals(code)) return ENGLISH;
        if ("zh-TW".equals(code)) return TRADITIONAL;
        return SIMPLIFIED;
    }

    private record Translation(String traditional, String english) {}

    private static final Map<String, Translation> MESSAGES = Map.ofEntries(
            Map.entry("开始使用", new Translation("開始使用", "Get started")),
            Map.entry("领取邀请注册的 Telegram 验证码", new Translation("取得邀請註冊的 Telegram 驗證碼", "Get a Telegram code for registration by invitation")),
            Map.entry("绑定账号：/bind 绑定码", new Translation("綁定帳號：/bind 綁定碼", "Link an account with /bind CODE")),
            Map.entry("解除这个 Telegram 绑定的全部账号", new Translation("解除此 Telegram 綁定的所有帳號", "Unlink all accounts from this Telegram chat")),
            Map.entry("查看可用指令", new Translation("查看可用指令", "Show available commands")),
            Map.entry("请在与机器人的私聊中领取验证码", new Translation("請在與機器人的私人對話中取得驗證碼", "Request a verification code in a private chat with the bot.")),
            Map.entry("邀请注册验证码（10 分钟有效，仅供本人使用）：", new Translation("邀請註冊驗證碼（10 分鐘內有效，請勿分享）：", "Registration code (valid for 10 minutes, do not share): ")),
            Map.entry("当前注册无需 Telegram 验证码", new Translation("目前註冊無需 Telegram 驗證碼", "Registration does not currently require a Telegram code.")),
            Map.entry("请发送 /bind <绑定码>，绑定码在个人中心获取", new Translation("請傳送 /bind <綁定碼>，可在個人中心取得綁定碼", "Send /bind CODE using the code from your profile.")),
            Map.entry("无法识别的指令，发送 /help 查看可用指令", new Translation("無法辨識指令，請傳送 /help 查看可用指令", "Unknown command. Send /help to see available commands.")),
            Map.entry("绑定码无效，请在个人中心重新获取", new Translation("綁定碼無效，請在個人中心重新取得", "Invalid linking code. Get a new code from your profile.")),
            Map.entry("绑定码已过期，请在个人中心重新获取", new Translation("綁定碼已過期，請在個人中心重新取得", "Linking code expired. Get a new code from your profile.")),
            Map.entry("账号 %s 绑定成功！后续将通过 Telegram 接收该账号的推送通知。可以用其他账号的绑定码继续绑定。", new Translation("帳號 %s 綁定成功！你將透過 Telegram 收到此帳號的通知。可使用其他帳號的綁定碼繼續綁定。", "Account %s linked. You will receive its notifications here. To link another account, use its linking code.")),
            Map.entry("绑定未保存，请在个人中心重新获取绑定码", new Translation("未能儲存綁定，請在個人中心重新取得綁定碼", "Could not save the link. Get a new code from your profile.")),
            Map.entry("已解除 %s 个账号的绑定，将不再接收这些账号的推送通知", new Translation("已解除 %s 個帳號的綁定，將不再收到這些帳號的通知", "Accounts unlinked: %s. You will no longer receive their notifications.")),
            Map.entry("当前未绑定任何账号", new Translation("目前未綁定任何帳號", "No accounts are linked.")),
            Map.entry("可用指令：\n/bind <绑定码> 绑定账号（在个人中心获取绑定码，可绑定多个账号）\n/unbind 解除这个 Telegram 绑定的全部账号\n/help 查看本帮助", new Translation("可用指令：\n/bind <綁定碼> 綁定帳號（可在個人中心取得綁定碼，可綁定多個帳號）\n/unbind 解除此 Telegram 綁定的所有帳號\n/help 查看說明", "Available commands:\n/bind CODE Link an account using the code from your profile. You can link multiple accounts.\n/unbind Unlink all accounts from this chat.\n/help Show this help.")),
            Map.entry("充值成功", new Translation("充值成功", "Top-up successful")),
            Map.entry("设备恢复在线", new Translation("設備恢復上線", "Device back online")),
            Map.entry("设备离线", new Translation("設備離線", "Device offline")),
            Map.entry("管理员通知", new Translation("管理員通知", "Admin notification")),
            Map.entry("自动续费成功", new Translation("自動續費成功", "Automatic renewal successful")),
            Map.entry("自动续费失败", new Translation("自動續費失敗", "Automatic renewal failed")),
            Map.entry("套餐到期提醒", new Translation("套餐到期提醒", "Plan expiration reminder")),
            Map.entry("流量提醒", new Translation("流量提醒", "Data usage reminder")),
            Map.entry("测试消息", new Translation("測試訊息", "Test message")),
            Map.entry("这是一条测试消息，收到即代表 Telegram 通知配置正常。", new Translation("這是一則測試訊息，收到即表示 Telegram 通知設定正常。", "This test message confirms that Telegram notifications are working.")),
            Map.entry("不限", new Translation("不限", "Unlimited")),
            Map.entry("未知", new Translation("未知", "Unknown")),
            Map.entry("未知错误", new Translation("未知錯誤", "Unknown error")),
            Map.entry("钱包余额不足", new Translation("錢包餘額不足", "Insufficient wallet balance")),
            Map.entry("钱包余额不足，请先充值", new Translation("錢包餘額不足，請先充值", "Insufficient wallet balance. Please top up first.")),
            Map.entry("已超过续费时限，自动续费已放弃，请手动续费", new Translation("已超過續費期限，自動續費已停止，請手動續費", "The automatic renewal deadline has passed. Please renew manually.")),
            Map.entry("套餐不存在或已下架", new Translation("套餐不存在或已下架", "Plan not found or no longer available")),
            Map.entry("用户不存在", new Translation("用戶不存在", "User not found")),
            Map.entry("账号已被禁用，无法购买套餐", new Translation("帳號已停用，無法購買套餐", "This account is disabled and cannot purchase plans.")),
            Map.entry("账号：", new Translation("帳號：", "Accounts: ")),
            Map.entry("、", new Translation("、", ", ")),
            Map.entry("已用流量：", new Translation("已用流量：", "Data used: ")),
            Map.entry("规则数：", new Translation("規則數：", "Rules: ")),
            Map.entry("金额：¥{amount}\n当前余额：¥{balance}", new Translation("金額：¥{amount}\n目前餘額：¥{balance}", "Amount: ¥{amount}\nCurrent balance: ¥{balance}")),
            Map.entry("设备「{name}」已离线", new Translation("設備「{name}」已離線", "Device “{name}” is offline")),
            Map.entry("设备「{name}」已恢复在线", new Translation("設備「{name}」已重新上線", "Device “{name}” is back online")),
            Map.entry("扣款金额：¥{amount}", new Translation("扣款金額：¥{amount}", "Amount charged: ¥{amount}")),
            Map.entry("原因：{reason}", new Translation("原因：{reason}", "Reason: {reason}")),
            Map.entry("您的套餐将于 {days} 天后到期，请及时续费", new Translation("您的套餐將於 {days} 天後到期，請及時續費", "Your plan expires in {days} days. Please renew before it expires.")),
            Map.entry("您的套餐流量已使用 {percent}%，即将用尽，请留意", new Translation("您的套餐流量已使用 {percent}%，即將用盡，請留意", "You have used {percent}% of your data allowance and are close to the limit."))
    );

    public String text(String source) {
        Translation translation = MESSAGES.get(source);
        if (translation == null || this == SIMPLIFIED) return source;
        return this == ENGLISH ? translation.english() : translation.traditional();
    }
}
