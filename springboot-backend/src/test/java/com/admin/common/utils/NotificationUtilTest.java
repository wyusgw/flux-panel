package com.admin.common.utils;

import com.admin.entity.DeviceGroup;
import com.admin.entity.Node;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.mapper.ForwardMapper;
import com.admin.service.DeviceGroupService;
import com.admin.service.TaskQueueService;
import com.admin.service.TelegramSendLogService;
import com.admin.service.UserService;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotificationUtilTest {

    private final UserService userService = mock(UserService.class);
    private final DeviceGroupService deviceGroupService = mock(DeviceGroupService.class);
    private final ViteConfigService configService = mock(ViteConfigService.class);
    private final TaskQueueService queue = mock(TaskQueueService.class);
    private final com.admin.service.NodeService nodeService = mock(com.admin.service.NodeService.class);
    private final NotificationUtil notification = new NotificationUtil();
    private final ViteConfig customTemplate = new ViteConfig();
    private final ViteConfig enabled = new ViteConfig();

    @BeforeEach
    void setUp() {
        ForwardMapper forwardMapper = mock(ForwardMapper.class);
        when(forwardMapper.selectCount(any())).thenReturn(7);
        ReflectionTestUtils.setField(notification, "forwardMapper", forwardMapper);
        ReflectionTestUtils.setField(notification, "userService", userService);
        ReflectionTestUtils.setField(notification, "nodeService", nodeService);
        when(nodeService.getVisibleNodeIds(any())).thenReturn(java.util.Collections.singleton(1L));
        ReflectionTestUtils.setField(notification, "deviceGroupService", deviceGroupService);
        ReflectionTestUtils.setField(notification, "viteConfigService", configService);
        ReflectionTestUtils.setField(notification, "taskQueueService", queue);
        ReflectionTestUtils.setField(notification, "telegramSendLogService", mock(TelegramSendLogService.class));
        ViteConfig config = new ViteConfig();
        config.setValue("token");
        enabled.setValue("true");
        when(configService.getOne(any())).thenAnswer(invocation -> {
            com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<?> wrapper = invocation.getArgument(0);
            wrapper.getSqlSegment();
            if (wrapper.getParamNameValuePairs().containsValue("telegram_tpl_payment_success")
                    || wrapper.getParamNameValuePairs().containsValue("telegram_tpl_expiry_reminder")) return customTemplate;
            if (wrapper.getParamNameValuePairs().containsValue("telegram_enabled")) {
                return enabled;
            }
            return wrapper.getParamNameValuePairs().containsValue("telegram_bot_token") ? config : null;
        });
        // 默认这个 Telegram 关联了多个账号，只关联一个的情况单独测试
        when(userService.count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(2);
        when(deviceGroupService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(Collections.<DeviceGroup>emptyList());
    }

    @Test
    void localizedDefaultsAndCustomTextKeepUserValues() {
        User user = user(1, "a<b", 1, "100");
        user.setPanelLanguage("en");
        notification.notifyPaymentSuccess(user, BigDecimal.ONE, BigDecimal.TEN);
        user.setPanelLanguage("zh-TW");
        notification.notifyRenewFailed(user, "钱包余额不足，请先充值");
        customTemplate.setValue("My template {amount}");
        notification.notifyPaymentSuccess(user, BigDecimal.ONE, BigDecimal.TEN);
        List<JSONObject> messages = sent();
        assertEquals("<b>Top-up successful</b>\nAccounts: a&lt;b\n\nAmount: ¥1\nCurrent balance: ¥10",
                messages.get(0).getString("text"));
        assertTrue(messages.get(1).getString("text").contains("原因：錢包餘額不足，請先充值"));
        assertTrue(messages.get(2).getString("text").endsWith("My template 1"));
    }

    @Test
    void expiryReminderUsesCurrentDayCountAndPreservesCustomWording() {
        User alice = user(1, "alice", 1, "100");
        alice.setPanelLanguage("en");
        notification.notifyExpiryReminder(alice, 1);
        notification.notifyExpiryReminder(alice, 2);
        List<JSONObject> messages = sent();
        assertTrue(messages.get(0).getString("text").endsWith("Your plan expires in 1 day. Please renew before it expires."));
        assertTrue(messages.get(1).getString("text").contains("expires in 2 days."));

        alice.setExpTime(System.currentTimeMillis() + 3600000L);
        when(userService.getById(1L)).thenReturn(alice);
        JSONObject queued = messages.get(1);
        assertTrue(notification.prepareQueuedMessage(queued).text().contains("expires in 1 day."));
        alice.setPanelLanguage("zh-TW");
        assertTrue(notification.prepareQueuedMessage(queued).text().contains("1 天後到期"));
        alice.setPanelLanguage("en");
        customTemplate.setValue("Days remaining: {days}");
        assertTrue(notification.prepareQueuedMessage(queued).text().endsWith("Days remaining: 1"));
    }

    @Test
    void disabledChannelWithConfiguredTokenDoesNotQueueNotifications() {
        enabled.setValue("false");
        User user = user(1, "alice", 1, "100");

        notification.notifyPaymentSuccess(user, BigDecimal.ONE, BigDecimal.TEN);
        deviceOffline(user);

        assertTrue(sent().isEmpty());
    }

    @Test
    void remindersReportAcceptanceOnlyWhenTheQueueReturnsAnId() {
        User alice = user(1, "alice", 1, "100");
        when(queue.enqueue(eq("TELEGRAM_NOTIFY"), isNull(), any(), any(), isNull())).thenReturn(null, 15L);
        assertFalse(notification.notifyExpiryReminder(alice, 3));
        assertTrue(notification.notifyFlowReminder(alice, 90));
        verify(queue).dispatch(15L);
    }

    private static User user(long id, String name, int role, String chatId) {
        User user = new User();
        user.setId(id);
        user.setUser(name);
        user.setRoleId(role);
        user.setTelegramChatId(chatId);
        user.setNotifyDeviceMode(3);
        user.setNotifyRenewMode(1);
        user.setNotifyExpiryMode(1);
        user.setNotifyFlowMode(1);
        user.setNotifyPaymentMode(1);
        return user;
    }

    private List<JSONObject> sent() {
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(queue, atLeast(0)).enqueue(eq("TELEGRAM_NOTIFY"), isNull(), payload.capture(), any(), isNull());
        return payload.getAllValues().stream().map(JSON::parseObject).collect(Collectors.toList());
    }

    @Test
    void queuedReminderRechecksCurrentBindingAndPreference() {
        User alice = user(1, "alice", 1, "100");
        alice.setFlow(100L);
        alice.setInFlow(90 * User.BYTES_PER_GB);
        notification.notifyFlowReminder(alice, 90);
        JSONObject queued = sent().get(0);
        when(userService.getById(1L)).thenReturn(alice);

        assertEquals(1L, notification.prepareQueuedMessage(queued).userId());
        alice.setNotifyFlowMode(0);
        assertEquals(null, notification.prepareQueuedMessage(queued));
        alice.setNotifyFlowMode(1);
        alice.setTelegramChatId("200");
        assertEquals(null, notification.prepareQueuedMessage(queued));
    }

    @Test
    void queuedRemindersUseCurrentUsageAndExpiry() {
        User alice = user(1, "alice", 1, "100");
        alice.setFlow(100L);
        alice.setInFlow(95 * User.BYTES_PER_GB);
        alice.setExpTime(System.currentTimeMillis() + 60_000);
        when(userService.getById(1L)).thenReturn(alice);
        notification.notifyFlowReminder(alice, 95);
        notification.notifyExpiryReminder(alice, 1);
        List<JSONObject> queued = sent();

        alice.setInFlow(92 * User.BYTES_PER_GB);
        alice.setNum(User.UNLIMITED_RULES);
        String text = notification.prepareQueuedMessage(queued.get(0)).text();
        assertTrue(text.contains("92%"));
        assertTrue(text.contains("已用流量：92.00 GiB / 100 GiB"));
        assertTrue(text.contains("规则数：7 / 不限"));
        assertTrue(notification.prepareQueuedMessage(queued.get(1)).text().contains("1 天"));

        alice.setInFlow(0L);
        alice.setExpTime(System.currentTimeMillis() + java.time.Duration.ofDays(30).toMillis());
        assertEquals(null, notification.prepareQueuedMessage(queued.get(0)));
        assertEquals(null, notification.prepareQueuedMessage(queued.get(1)));
    }

    @Test
    void queuedDeviceAlertRebuildsTheSharedMessageForEligibleAccounts() {
        User admin = user(1, "root", 0, "100");
        User alice = user(2, "alice", 1, "100");
        deviceOffline(admin, alice);
        JSONObject queued = sent().get(0);
        Node node = new Node();
        node.setId(1L);
        node.setStatus(0);
        when(nodeService.getById(1L)).thenReturn(node);
        when(userService.listByIds(Arrays.asList(1L, 2L))).thenReturn(Arrays.asList(admin, alice));
        admin.setTelegramChatId(null);

        NotificationUtil.QueuedMessage message = notification.prepareQueuedMessage(queued);
        assertEquals(2L, message.userId());
        assertTrue(message.text().contains("alice"));
        assertFalse(message.text().contains("root"));
        assertFalse(message.text().contains("[管理员通知]"));
        node.setStatus(1);
        assertEquals(null, notification.prepareQueuedMessage(queued));
    }

    private void deviceOffline(User... candidates) {
        when(userService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(new ArrayList<>(Arrays.asList(candidates)));
        Node node = new Node();
        node.setId(1L);
        node.setName("HK-1");
        notification.notifyDeviceStatus(node, false);
    }

    @Test
    void sameTelegramGetsOneDeviceMessageListingAccounts() {
        deviceOffline(user(1, "alice", 1, "100"), user(2, "bob", 1, "100"));
        List<JSONObject> messages = sent();
        assertEquals(1, messages.size());
        assertEquals("100", messages.get(0).getString("chatId"));
        assertTrue(messages.get(0).getString("text").contains("账号：alice、bob"));
        assertTrue(messages.get(0).getString("text").contains("HK-1"));
    }

    @Test
    void deviceMessagesUseEachChatsFirstEligibleAccountLanguage() {
        User alice = user(1, "alice", 1, "100");
        User bob = user(2, "bob", 1, "200");
        alice.setPanelLanguage("zh-TW");
        bob.setPanelLanguage("en");
        deviceOffline(alice, bob, user(3, "carol", 1, "100"));
        List<JSONObject> messages = sent();
        assertEquals(2, messages.size());
        assertTrue(messages.get(0).getString("text").contains("設備「HK-1」已離線"));
        assertTrue(messages.get(1).getString("text").contains("Device “HK-1” is offline"));
    }

    @Test
    void differentTelegramsEachGetTheirOwnMessage() {
        deviceOffline(user(1, "alice", 1, "100"), user(2, "bob", 1, "200"), user(3, "carol", 1, "100"));
        List<JSONObject> messages = sent();
        assertEquals(2, messages.size());
        assertTrue(messages.get(0).getString("text").contains("账号：alice、carol"));
        assertEquals("200", messages.get(1).getString("chatId"));
        assertTrue(messages.get(1).getString("text").contains("账号：bob"));
    }

    @Test
    void adminStyleWinsWhenAnyMergedAccountIsAdmin() {
        deviceOffline(user(1, "alice", 1, "100"), user(2, "root", 0, "100"), user(3, "bob", 1, "200"));
        List<JSONObject> messages = sent();
        assertTrue(messages.get(0).getString("text").contains("[管理员通知]"));
        assertFalse(messages.get(1).getString("text").contains("[管理员通知]"));
    }

    @Test
    void userDoesNotHearAboutNodesTheyCannotSee() {
        when(nodeService.getVisibleNodeIds(any())).thenReturn(java.util.Collections.singleton(99L));

        deviceOffline(user(1, "alice", 1, "100"));

        assertEquals(0, sent().size());
    }

    @Test
    void lookupFailureSendsNothingToThatUserButAdminsStillHear() {
        when(nodeService.getVisibleNodeIds(any())).thenThrow(new RuntimeException("db down"));

        deviceOffline(user(1, "alice", 1, "100"), user(2, "root", 0, "200"));

        assertEquals(1, sent().size());
        assertTrue(sent().get(0).getString("text").contains("管理员通知"));
    }

    @Test
    void accountsNotInScopeAreNotListed() {
        User off = user(2, "bob", 1, "100");
        off.setNotifyDeviceMode(0);
        deviceOffline(user(1, "alice", 1, "100"), off);
        String text = sent().get(0).getString("text");
        assertTrue(text.contains("账号：alice"));
        assertFalse(text.contains("bob"));
    }

    @Test
    void personalNotificationsKeepOnePerAccountWithItsName() {
        notification.notifyExpiryReminder(user(1, "alice", 1, "100"), 3);
        notification.notifyExpiryReminder(user(2, "bob", 1, "100"), 5);
        List<JSONObject> messages = sent();
        assertEquals(2, messages.size());
        assertTrue(messages.get(0).getString("text").contains("账号：alice"));
        assertTrue(messages.get(1).getString("text").contains("账号：bob"));
    }

    @Test
    void everyPersonalNotificationCarriesTheAccountName() {
        User alice = user(1, "alice", 1, "100");
        notification.notifyPaymentSuccess(alice, BigDecimal.ONE, BigDecimal.TEN);
        notification.notifyRenewSuccess(alice, BigDecimal.ONE);
        notification.notifyRenewFailed(alice, "x");
        notification.notifyExpiryReminder(alice, 1);
        notification.notifyFlowReminder(alice, 90);
        List<JSONObject> messages = sent();
        assertEquals(5, messages.size());
        messages.forEach(message -> assertTrue(message.getString("text").contains("账号：alice"), message.getString("text")));
    }

    @Test
    void accountNameIsEscapedForTelegramHtml() {
        notification.notifyExpiryReminder(user(1, "a<b>&c", 1, "100"), 1);
        assertTrue(sent().get(0).getString("text").contains("账号：a&lt;b&gt;&amp;c"));
    }

    @Test
    void singleBoundAccountGetsNoAccountLine() {
        when(userService.count(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class))).thenReturn(1);
        User alice = user(1, "alice", 1, "100");
        notification.notifyPaymentSuccess(alice, BigDecimal.ONE, BigDecimal.TEN);
        notification.notifyRenewSuccess(alice, BigDecimal.ONE);
        notification.notifyRenewFailed(alice, "x");
        notification.notifyExpiryReminder(alice, 1);
        notification.notifyFlowReminder(alice, 90);
        deviceOffline(alice);
        List<JSONObject> messages = sent();
        assertEquals(6, messages.size());
        messages.forEach(message -> {
            assertFalse(message.getString("text").contains("账号："), message.getString("text"));
            assertFalse(message.getString("text").contains("alice"), message.getString("text"));
            assertTrue(message.getString("text").contains("</b>\n\n"), message.getString("text"));
        });
    }

    @Test
    void twoBoundAccountsShowTheNameEvenWhenOnlyOneIsInScope() {
        User off = user(2, "bob", 1, "100");
        off.setNotifyDeviceMode(0);
        deviceOffline(user(1, "alice", 1, "100"), off);
        assertTrue(sent().get(0).getString("text").contains("账号：alice"));
    }

    @Test
    void noRecipientsMeansNoMessage() {
        User off = user(1, "alice", 1, "100");
        off.setNotifyDeviceMode(0);
        deviceOffline(off);
        verify(queue, never()).enqueue(anyString(), any(), anyString(), any(), any());
    }
}
