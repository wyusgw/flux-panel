package com.admin.service.impl;

import com.alibaba.fastjson.JSONObject;
import com.admin.common.dto.RechargeDto;
import com.admin.entity.Order;
import com.admin.entity.User;
import com.admin.entity.ViteConfig;
import com.admin.service.UserService;
import com.admin.service.ViteConfigService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RechargePayOptionsTest {

    @Test
    void gatewaySubjectUsesOnlySupportedLanguages() {
        assertEquals("Wallet top-up", RechargeServiceImpl.rechargeSubject("en"));
        assertEquals("錢包充值", RechargeServiceImpl.rechargeSubject("zh-TW"));
        assertEquals("钱包充值", RechargeServiceImpl.rechargeSubject("zh-CN"));
        assertEquals("钱包充值", RechargeServiceImpl.rechargeSubject(null));
        assertEquals("钱包充值", RechargeServiceImpl.rechargeSubject("other"));
    }

    @Test
    void archivedWechatCredentialsExcludeTheSigningKeyAndOrderResponses() throws Exception {
        JSONObject channel = JSONObject.parseObject("""
                {"type":"wechatnative","config":{"pid":"merchant","appId":"app","publicKey":"platform",
                   "apiV3Key":"callback-key","secret":"private-signing-key","url":"https://gateway.invalid"}}
                """);
        String snapshot = RechargeServiceImpl.paymentVerification(channel);
        JSONObject config = JSONObject.parseObject(snapshot).getJSONObject("config");
        assertEquals("callback-key", config.getString("apiV3Key"));
        assertFalse(config.containsKey("secret"));
        assertFalse(config.containsKey("url"));
        Order order = new Order();
        order.setPaymentVerification(snapshot);
        assertFalse(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(order).contains("paymentVerification"));
        assertFalse(com.alibaba.fastjson.JSON.toJSONString(order).contains("callback-key"));
    }

    @Test
    void disablingAChannelKeepsVerificationForPendingOrders() {
        JSONObject before = JSONObject.parseObject(
                "{\"type\":\"wechatnative\",\"enabled\":true,\"config\":{\"pid\":\"merchant\",\"apiV3Key\":\"old\"}}");
        JSONObject after = JSONObject.parseObject(before.toJSONString());
        after.put("enabled", false);
        assertTrue(ViteConfigServiceImpl.keepsPaymentVerification(before, after));
        after.getJSONObject("config").put("apiV3Key", "new");
        assertFalse(ViteConfigServiceImpl.keepsPaymentVerification(before, after));
        assertFalse(ViteConfigServiceImpl.keepsPaymentVerification(before, null));
    }

    @Test
    void legacyChannelsUseTheFirstSupportedPaymentType() {
        assertNull(RechargeServiceImpl.configuredEpayPayType(new JSONObject()));
        assertNull(RechargeServiceImpl.configuredEpayPayType(JSONObject.parseObject("{\"payTypes\":[]}")));
        JSONObject channel = JSONObject.parseObject("{\"payTypes\":[\"bank\",\"wxpay\",\"alipay\",\"usdt\"]}");
        assertEquals("wxpay", RechargeServiceImpl.configuredEpayPayType(channel));
    }

    @Test
    void singlePaymentTypeAcceptsCustomAndBlankValues() {
        assertEquals("usdt.tron", RechargeServiceImpl.configuredEpayPayType(
                JSONObject.parseObject("{\"payTypes\":[\" usdt.tron \"]}")));
        assertNull(RechargeServiceImpl.configuredEpayPayType(JSONObject.parseObject("{\"payTypes\":[\" \"]}")));
        assertFalse(RechargeServiceImpl.exceedsPayTypeLength(" " + "😀".repeat(20) + " "));
        assertTrue(RechargeServiceImpl.exceedsPayTypeLength("😀".repeat(21)));
    }

    @Test
    void rechargeUsesConfiguredCustomTypeInGatewayUrlAndOrder() {
        var recharge = spy(new RechargeServiceImpl());
        var configs = mock(ViteConfigService.class);
        var users = mock(UserService.class);
        ReflectionTestUtils.setField(recharge, "viteConfigService", configs);
        ReflectionTestUtils.setField(recharge, "userService", users);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers.startsWith("SELECT COALESCE(SUM(amount)"),
                org.mockito.ArgumentMatchers.eq(BigDecimal.class), any(), any(), any())).thenReturn(BigDecimal.ZERO);
        ReflectionTestUtils.setField(recharge, "jdbc", jdbc);
        var config = new ViteConfig();
        config.setValue("""
                [{"id":"gateway","name":"台灣，账单 A","type":"epay","enabled":true,
                  "payTypes":["usdt.tron"],"config":{"url":"https://gateway.test","pid":"1","secret":"fixture"}}]
                """);
        when(configs.getOne(any())).thenReturn(null, config);
        var user = new User();
        user.setId(1L);
        user.setWalletBalance(BigDecimal.ZERO);
        when(users.getOne(any())).thenReturn(user);
        doReturn(true).when(recharge).save(any(Order.class));
        doReturn(null).when(recharge).getOne(any());

        var request = new RechargeDto();
        request.setChannelId("gateway");
        request.setLanguage("en");
        request.setAmount(BigDecimal.TEN);
        request.setRequestId("0123456789abcdef0123456789abcdef");
        var httpRequest = new MockHttpServletRequest();
        String payload = Base64.getUrlEncoder().encodeToString("{\"sub\":\"1\"}".getBytes(StandardCharsets.UTF_8));
        httpRequest.addHeader("Authorization", "fixture." + payload + ".fixture");
        var previousRequest = RequestContextHolder.getRequestAttributes();
        try {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(httpRequest));
            var result = recharge.createRechargeOrder(request, "https://panel.test");
            assertEquals(0, result.getCode());
            String payUrl = ((JSONObject) result.getData()).getString("payUrl");
            assertTrue(payUrl.contains("&type=usdt.tron&"));
            assertTrue(payUrl.contains("name=Wallet+top-up"));
            request.setLanguage("zh-TW");
            var stored = ArgumentCaptor.forClass(Order.class);
            verify(recharge).save(stored.capture());
            doReturn(stored.getValue()).when(recharge).getOne(any());
            var replay = (JSONObject) recharge.createRechargeOrder(request, "https://panel.test").getData();
            assertEquals(stored.getValue().getOrderNo(), replay.getString("orderNo"));
            assertEquals(payUrl, replay.getString("payUrl"));
            request.setAmount(BigDecimal.ONE);
            assertEquals(409, recharge.createRechargeOrder(request, "https://panel.test").getCode());
            request.setAmount(BigDecimal.TEN);
            var resumed = (JSONObject) recharge.resumeRechargeOrder(stored.getValue().getOrderNo()).getData();
            assertEquals(payUrl, resumed.getString("payUrl"));
            assertFalse(resumed.containsKey("config"));
            assertFalse(((JSONObject) recharge.getRechargeOrderStatus(stored.getValue().getOrderNo()).getData()).containsKey("payUrl"));
            stored.getValue().setOrderStatus(1);
            var settled = (JSONObject) recharge.createRechargeOrder(request, "https://panel.test").getData();
            assertEquals(1, settled.getIntValue("orderStatus"));
            assertFalse(settled.containsKey("payUrl"));
        } finally {
            RequestContextHolder.setRequestAttributes(previousRequest);
        }
        var order = ArgumentCaptor.forClass(Order.class);
        verify(recharge).save(order.capture());
        assertEquals("台灣，账单 A", order.getValue().getDisplayName());
        assertEquals("usdt.tron", order.getValue().getPayType());
        assertTrue(order.getValue().getInfo().contains("usdt.tron"));
    }

    @Test
    void feeRateParsing() {
        assertEquals(0, BigDecimal.ZERO.compareTo(RechargeServiceImpl.parseFeeRate(null)));
        assertEquals(0, BigDecimal.ZERO.compareTo(RechargeServiceImpl.parseFeeRate("0.0")));
        assertEquals(0, new BigDecimal("3").compareTo(RechargeServiceImpl.parseFeeRate(" 3 ")));
        assertNull(RechargeServiceImpl.parseFeeRate("-1"));
        assertNull(RechargeServiceImpl.parseFeeRate("101"));
        assertNull(RechargeServiceImpl.parseFeeRate("abc"));
    }

    @Test
    void payAmountAddsRoundedFee() {
        assertEquals("103.00", RechargeServiceImpl.payAmountOf(new BigDecimal("100.00"), new BigDecimal("3")).toPlainString());
        assertEquals("10.00", RechargeServiceImpl.payAmountOf(new BigDecimal("10.00"), BigDecimal.ZERO).toPlainString());
        // 0.15 × 2.5% = 0.00375 → 0.00
        assertEquals("0.15", RechargeServiceImpl.payAmountOf(new BigDecimal("0.15"), new BigDecimal("2.5")).toPlainString());
        // 1.00 × 0.6% = 0.006 → 0.01
        assertEquals("1.01", RechargeServiceImpl.payAmountOf(new BigDecimal("1.00"), new BigDecimal("0.6")).toPlainString());
    }

    @Test
    void configCompletenessPerType() {
        assertTrue(RechargeServiceImpl.isConfigComplete("epay", JSONObject.parseObject("{\"url\":\"u\",\"pid\":\"1\",\"secret\":\"s\"}")));
        assertFalse(RechargeServiceImpl.isConfigComplete("epay", JSONObject.parseObject("{\"url\":\"u\",\"secret\":\"s\"}")));
        assertTrue(RechargeServiceImpl.isConfigComplete("epusdt", JSONObject.parseObject("{\"url\":\"u\",\"secret\":\"s\"}")));
        assertFalse(RechargeServiceImpl.isConfigComplete("tokenpay", JSONObject.parseObject("{\"url\":\"u\",\"secret\":\"s\"}")));
        assertTrue(RechargeServiceImpl.isConfigComplete("tokenpay", JSONObject.parseObject("{\"url\":\"u\",\"secret\":\"s\",\"currency\":\"USDT_TRC20\"}")));
        assertTrue(RechargeServiceImpl.isConfigComplete("cryptomus", JSONObject.parseObject("{\"pid\":\"m\",\"secret\":\"s\"}")));
        assertTrue(RechargeServiceImpl.isConfigComplete("alipayf2f", JSONObject.parseObject("{\"pid\":\"2021\",\"secret\":\"k\",\"publicKey\":\"p\"}")));
        assertFalse(RechargeServiceImpl.isConfigComplete("alipayf2f", JSONObject.parseObject("{\"pid\":\"2021\",\"secret\":\"k\"}")));
        assertTrue(RechargeServiceImpl.isConfigComplete("wechatnative", JSONObject.parseObject(
                "{\"pid\":\"1900\",\"appId\":\"wx\",\"serialNo\":\"S\",\"secret\":\"k\",\"apiV3Key\":\"v\",\"publicKey\":\"p\"}")));
        assertFalse(RechargeServiceImpl.isConfigComplete("wechatnative", JSONObject.parseObject(
                "{\"pid\":\"1900\",\"appId\":\"wx\",\"secret\":\"k\",\"apiV3Key\":\"v\",\"publicKey\":\"p\"}")));
        assertFalse(RechargeServiceImpl.isConfigComplete("unknown", JSONObject.parseObject("{\"url\":\"u\",\"pid\":\"1\",\"secret\":\"s\"}")));
    }

    @Test
    void cryptomusAmountConversion() {
        assertEquals("103.00", RechargeServiceImpl.cryptomusAmount(new BigDecimal("103"), "CNY", null).toPlainString());
        // 100 ÷ 7.2 = 13.888… 向上取整到 13.89
        assertEquals("13.89", RechargeServiceImpl.cryptomusAmount(new BigDecimal("100.00"), "USD", "7.2").toPlainString());
        assertNull(RechargeServiceImpl.cryptomusAmount(new BigDecimal("100.00"), "USD", null));
        assertNull(RechargeServiceImpl.cryptomusAmount(new BigDecimal("100.00"), "USD", "0"));
        assertEquals("USD", RechargeServiceImpl.cryptomusCurrency(JSONObject.parseObject("{\"currency\":\" usd \"}")));
        assertEquals("CNY", RechargeServiceImpl.cryptomusCurrency(new JSONObject()));
    }
}
