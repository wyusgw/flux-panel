package com.admin.service.impl;

import com.admin.common.dto.RechargeDto;
import com.admin.common.lang.R;
import com.admin.common.utils.EpayUtil;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.NotificationUtil;
import com.admin.entity.ViteConfig;
import com.admin.mapper.OrderMapper;
import com.admin.mapper.UserMapper;
import com.admin.service.OrderService;
import com.admin.service.InviteCommissionService;
import org.springframework.transaction.support.TransactionTemplate;
import com.admin.service.RechargeService;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RechargeConsistencyTest {
    private static final String FIRST_REQUEST = "0123456789abcdef0123456789abcdef";
    private static final String SECOND_REQUEST = "fedcba9876543210fedcba9876543210";
    private static final String THIRD_REQUEST = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager transactions;
    private RechargeService recharge;
    private OrderService orders;
    private UserServiceImpl users;

    @BeforeEach
    void setUp() throws Exception {
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName(UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER").build();
        jdbc = new JdbcTemplate(database);
        transactions = new DataSourceTransactionManager(database);
        String schema = Files.readString(Path.of("..", "database", "install.sql"));
        for (String table : List.of("user", "orders", "recharge_checkout_request", "recharge_gateway_trade")) {
            String prefix = table.startsWith("recharge_") ? "CREATE TABLE IF NOT EXISTS " : "CREATE TABLE ";
            int start = schema.indexOf(prefix + "`" + table + "` (");
            int end = schema.indexOf(") ENGINE=InnoDB", start);
            jdbc.execute(schema.substring(start, end).replace("`id` int(10) NOT NULL", "`id` BIGINT AUTO_INCREMENT PRIMARY KEY")
                    .replace(" CHARACTER SET ascii COLLATE ascii_bin", "")
                    .replace(" CHARACTER SET utf8mb4 COLLATE utf8mb4_bin", "") + ")");
        }
        jdbc.execute("CREATE UNIQUE INDEX unique_order_no ON orders(order_no)");
        jdbc.update("INSERT INTO user (id,user,pwd,role_id,flow,flow_reset_time,num,created_time,status,wallet_balance) "
                + "VALUES (5,'fixture','unused',1,1,-1,10,0,1,30.00)");

        var configuration = new MybatisConfiguration();
        configuration.addMapper(OrderMapper.class);
        configuration.addMapper(UserMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(configuration);
        var session = new SqlSessionTemplate(factory.getObject());

        users = new UserServiceImpl();
        ReflectionTestUtils.setField(users, "baseMapper", session.getMapper(UserMapper.class));
        var gateway = new RechargeServiceImpl();
        ReflectionTestUtils.setField(gateway, "baseMapper", session.getMapper(OrderMapper.class));
        ReflectionTestUtils.setField(gateway, "userService", users);
        ReflectionTestUtils.setField(gateway, "jdbc", jdbc);
        ReflectionTestUtils.setField(gateway, "inviteCommissionService", new InviteCommissionService(jdbc, new TransactionTemplate(transactions)));
        ReflectionTestUtils.setField(gateway, "notificationUtil", mock(NotificationUtil.class));
        var configs = mock(ViteConfigService.class);
        var channels = new ViteConfig();
        channels.setValue("""
                [{"id":"main","name":"main","type":"epay","enabled":true,"config":{"url":"https://gateway.invalid/pay/","pid":"1","secret":"fixture"}},
                 {"id":"long-token","name":"TokenPay","type":"tokenpay","enabled":true,"config":{"url":"https://gateway.invalid/pay","secret":"fixture","currency":"ABCDEFGHIJKLMNOPQRSTU"}},
                 {"id":"fee","name":"fee","type":"epay","enabled":true,"config":{"url":"https://gateway.invalid/pay","pid":"1","secret":"fixture","feeRate":"1"}},
                 {"id":"alias","name":"alias","type":"epay","enabled":true,"config":{"url":"https://GATEWAY.invalid/pay","pid":"1","secret":"fixture"}},
                 {"id":"other","name":"other","type":"epay","enabled":true,"config":{"url":"https://gateway.invalid/pay","pid":"2","secret":"fixture"}}]
                """);
        when(configs.getOne(any())).thenAnswer(call -> {
            QueryWrapper<?> query = call.getArgument(0);
            query.getSqlSegment();
            if (query.getParamNameValuePairs().containsValue("invite_commission_percent")) {
                var percent = new ViteConfig();
                percent.setValue("10");
                return percent;
            }
            return query.getParamNameValuePairs().containsValue(RechargeServiceImpl.CONFIG_PAYMENT_CHANNELS) ? channels : null;
        });
        ReflectionTestUtils.setField(gateway, "viteConfigService", configs);
        recharge = transactional(gateway, RechargeService.class);

        var orderService = new OrderServiceImpl();
        ReflectionTestUtils.setField(orderService, "baseMapper", session.getMapper(OrderMapper.class));
        orders = transactional(orderService, OrderService.class);

        ReflectionTestUtils.setField(JwtUtil.class, "SECRET_KEY", "local-test-only-recharge");
        login(5L);
    }

    @Test
    void rejectsUnrepresentableAmountsBeforeCheckout() {
        var dto = new RechargeDto();
        dto.setChannelId("fee");
        dto.setRequestId(FIRST_REQUEST);
        dto.setAmount(new BigDecimal("100000000"));
        assertEquals("充值金额不能超过 99999999.99 元", recharge.createRechargeOrder(dto, "").getMsg());
        dto.setAmount(new BigDecimal("99999999.99"));
        assertEquals("含手续费的实付金额不能超过 99999999.99 元", recharge.createRechargeOrder(dto, "").getMsg());
        assertEquals(0, orderCount());
    }

    @Test
    void checksWalletCapacityAcrossPendingOrdersAndReplays() {
        jdbc.update("UPDATE user SET wallet_balance=99999979.99 WHERE id=5");
        String first = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        String second = checkout("other", SECOND_REQUEST, null).getString("orderNo");
        assertEquals(first, checkout("main", THIRD_REQUEST, null).getString("orderNo"));
        assertEquals("钱包余额与待支付充值合计不能超过 99999999.99 元", create("alias", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", null).getMsg());
        assertEquals("success", settle(second, "2", "trade-2"));
        assertEquals("success", settle(first, "1", "trade-1"));
        assertEquals(new BigDecimal("99999999.99"), balance());
        assertEquals(2, orderCount());
    }

    @Test
    void creditsPreviouslyIssuedOrdersEvenWhenTheWalletHasReachedItsCheckoutLimit() {
        String first = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        jdbc.update("UPDATE user SET wallet_balance=99999999.50 WHERE id=5");
        assertEquals("success", settle(first, "1", "trade-1"));
        assertEquals("success", settle(first, "1", "trade-1"));
        assertEquals(new BigDecimal("100000009.50"), balance());
    }

    @Test
    void rejectsLegacyTokenPayCurrencyBeforeContactingTheGateway() {
        assertEquals("TokenPay 币种不能超过 20 个字符", create("long-token", FIRST_REQUEST, null).getMsg());
        assertEquals(0, orderCount());
    }

    private void login(long userId) {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", JwtUtil.generateToken(users.getById(userId)));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        if (database != null) {
            database.shutdown();
        }
    }

    @Test
    void differentBrowserRequestsReuseThePayableOrderAndKeepTheAliasAfterSettlement() {
        JSONObject first = checkout("main", FIRST_REQUEST, null);
        JSONObject retry = checkout("main", SECOND_REQUEST, null);
        String orderNo = first.getString("orderNo");
        assertEquals(orderNo, retry.getString("orderNo"));
        assertEquals(first.getString("payUrl"), retry.getString("payUrl"));
        assertEquals(1, orderCount());

        assertEquals("success", settle(orderNo, "1", "trade-1"));
        JSONObject paid = checkout("main", SECOND_REQUEST, null);
        assertEquals(orderNo, paid.getString("orderNo"));
        assertEquals(1, paid.getIntValue("orderStatus"));
        assertFalse(paid.containsKey("payUrl"));
        assertEquals(1, orderCount());
    }

    @Test
    void brokenCheckoutCanBeReplacedAndALateCallbackStillCreditsItOnce() {
        String original = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        assertNotEquals(0, recharge.cancelUnrecoverable(original).getCode());
        JSONObject snapshot = JSONObject.parseObject(jdbc.queryForObject(
                "SELECT payment_verification FROM orders WHERE order_no=?", String.class, original));
        snapshot.remove("checkout");
        jdbc.update("UPDATE orders SET payment_verification=? WHERE order_no=?", snapshot.toJSONString(), original);
        R warning = create("main", SECOND_REQUEST, null);
        assertEquals(409, warning.getCode());
        assertEquals(original, ((Map<?, ?>) warning.getData()).get("unrecoverableOrderNo"));
        assertEquals(409, recharge.resumeRechargeOrder(original).getCode());
        jdbc.update("INSERT INTO user (id,user,pwd,role_id,flow,flow_reset_time,num,created_time,status,wallet_balance) "
                + "VALUES (6,'second','unused',1,1,-1,10,0,1,30.00)");
        login(6L);
        assertNotEquals(0, recharge.cancelUnrecoverable(original).getCode());
        login(5L);
        assertEquals(0, recharge.cancelUnrecoverable(original).getCode());
        assertEquals(0, recharge.cancelUnrecoverable(original).getCode());
        assertNotEquals(original, checkout("main", SECOND_REQUEST, original).getString("orderNo"));
        assertEquals("success", settle(original, "1", "late"));
        assertEquals("success", settle(original, "1", "late"));
        assertEquals(1, ((JSONObject) recharge.cancelUnrecoverable(original).getData()).getIntValue("orderStatus"));
        assertEquals(new BigDecimal("40.00"), balance());
    }

    @Test
    void cancelledCheckoutRequiresConfirmationAndASettlementInvalidatesTheConfirmation() {
        String firstOrder = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        long id = jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, firstOrder);
        assertEquals(0, orders.updateOrderStatus(id, 2).getCode());
        R warning = create("main", SECOND_REQUEST, null);
        assertEquals(409, warning.getCode());
        assertEquals(firstOrder, ((Map<?, ?>) warning.getData()).get("cancelledOrderNo"));
        assertEquals(1, orderCount());

        assertEquals("success", settle(firstOrder, "1", "trade-1"));
        assertEquals(409, create("main", SECOND_REQUEST, firstOrder).getCode());
        assertEquals(1, orderCount());
    }

    @Test
    void replacingAStillCancelledCheckoutRequiresItsExactOrderNumber() {
        String firstOrder = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        long id = jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, firstOrder);
        assertEquals(0, orders.updateOrderStatus(id, 2).getCode());
        assertEquals(409, create("main", SECOND_REQUEST, "unrelated-order").getCode());
        String replacement = checkout("main", SECOND_REQUEST, firstOrder).getString("orderNo");
        assertNotEquals(firstOrder, replacement);
        assertEquals(2, orderCount());
        assertEquals(replacement, checkout("main", THIRD_REQUEST, null).getString("orderNo"));
    }

    @Test
    void oneMerchantTradeCannotCreditTwoChannelsAndAnotherMerchantCanReuseItsOwnNumber() {
        String first = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        String duplicate = checkout("alias", SECOND_REQUEST, null).getString("orderNo");
        String other = checkout("other", THIRD_REQUEST, null).getString("orderNo");

        assertEquals("success", settle(first, "1", "trade-1"));
        assertEquals("success", settle(first, "1", "trade-1"));
        assertThrows(IllegalStateException.class, () -> settle(duplicate, "1", "trade-1"));
        assertEquals(new BigDecimal("40.00"), balance());
        assertEquals(0, jdbc.queryForObject("SELECT order_status FROM orders WHERE order_no = ?", Integer.class, duplicate));
        assertEquals("success", settle(other, "2", "trade-1"));
        assertEquals(new BigDecimal("50.00"), balance());
    }

    @Test
    void alreadyPaidOrdersRetainDeduplicationBeforeMigrationAndAfterManualCredit() {
        String first = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        String duplicate = checkout("alias", SECOND_REQUEST, null).getString("orderNo");
        long id = jdbc.queryForObject("SELECT id FROM orders WHERE order_no = ?", Long.class, first);
        assertEquals(0, recharge.markOrderPaidManually(id).getCode());
        assertEquals("success", settle(first, "1", "trade-1"));
        assertEquals(new BigDecimal("40.00"), balance());

        jdbc.update("DELETE FROM recharge_gateway_trade");
        assertThrows(IllegalStateException.class, () -> settle(duplicate, "1", "trade-1"));
        assertEquals(new BigDecimal("40.00"), balance());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM recharge_gateway_trade", Integer.class));
    }

    @Test
    void manualCreditAndRepeatedGatewayCallbacksShareOneInviterReceipt() {
        jdbc.update("INSERT INTO user (id,user,pwd,role_id,flow,flow_reset_time,num,created_time,status,wallet_balance) "
                + "VALUES (6,'inviter','unused',1,1,-1,10,0,1,0)");
        jdbc.update("UPDATE user SET inviter_id=6 WHERE id=5");
        String first = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        long id = jdbc.queryForObject("SELECT id FROM orders WHERE order_no=?", Long.class, first);
        assertEquals(0, recharge.markOrderPaidManually(id).getCode());
        assertEquals("success", settle(first, "1", "trade-1"));
        String next = checkout("other", SECOND_REQUEST, null).getString("orderNo");
        assertEquals("success", settle(next, "2", "trade-2"));
        assertEquals(new BigDecimal("1.00"), users.getById(6L).getWalletBalance());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE type='invite_commission'", Integer.class));
    }

    @Test
    void concurrentCallbacksAcrossDifferentWalletsCanClaimTheTradeOnlyOnce() throws Exception {
        String first = checkout("main", FIRST_REQUEST, null).getString("orderNo");
        jdbc.update("INSERT INTO user (id,user,pwd,role_id,flow,flow_reset_time,num,created_time,status,wallet_balance) "
                + "VALUES (6,'second','unused',1,1,-1,10,0,1,30.00)");
        login(6L);
        String duplicate = checkout("alias", SECOND_REQUEST, null).getString("orderNo");

        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> {
                start.await();
                return settleOnce(first);
            });
            var b = executor.submit(() -> {
                start.await();
                return settleOnce(duplicate);
            });
            start.countDown();
            assertNotEquals(a.get(5, TimeUnit.SECONDS), b.get(5, TimeUnit.SECONDS));
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM recharge_gateway_trade", Integer.class));
        assertEquals(new BigDecimal("70.00"), jdbc.queryForObject("SELECT SUM(wallet_balance) FROM user", BigDecimal.class));
    }

    private boolean settleOnce(String orderNo) {
        try {
            return "success".equals(settle(orderNo, "1", "trade-1"));
        } catch (IllegalStateException e) {
            if (!e.getMessage().contains("网关交易已关联其他充值订单")) {
                throw e;
            }
            return false;
        }
    }

    private <T> T transactional(T target, Class<T> type) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }

    private R create(String channel, String requestId, String replaces) {
        var dto = new RechargeDto();
        dto.setAmount(BigDecimal.TEN);
        dto.setChannelId(channel);
        dto.setRequestId(requestId);
        dto.setReplaceCancelledOrderNo(replaces);
        return recharge.createRechargeOrder(dto, "https://panel.invalid");
    }

    private JSONObject checkout(String channel, String requestId, String replaces) {
        R result = create(channel, requestId, replaces);
        assertEquals(0, result.getCode(), result.getMsg());
        return (JSONObject) result.getData();
    }

    private String settle(String localOrderNo, String merchant, String tradeNo) {
        Map<String, String> callback = new HashMap<>(Map.of(
                "out_trade_no", localOrderNo, "trade_no", tradeNo,
                "trade_status", "TRADE_SUCCESS", "pid", merchant, "money", "10.00"));
        callback.put("sign", EpayUtil.sign(callback, "fixture"));
        return recharge.handleEpayNotify(callback);
    }

    private int orderCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders", Integer.class);
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("SELECT wallet_balance FROM user WHERE id = 5", BigDecimal.class);
    }
}
