package com.admin.service.impl;

import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.NotificationUtil;
import com.admin.common.task.AutoRenewAsync;
import com.admin.controller.OrderController;
import com.admin.entity.PackagePlan;
import com.admin.entity.RedeemCode;
import com.admin.mapper.OrderMapper;
import com.admin.mapper.TaskQueueMapper;
import com.admin.mapper.TaskQueueNodeMapper;
import com.admin.mapper.UserMapper;
import com.admin.service.ForwardService;
import com.admin.service.OrderService;
import com.admin.service.PackagePlanService;
import com.admin.service.RedeemCodeService;
import com.admin.service.TaskErrorLogService;
import com.admin.service.TaskQueueService;
import com.admin.service.impl.task.OrderPurchaseTaskHandler;
import com.admin.service.impl.task.OrderRenewTaskHandler;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WalletOrderRetryTest {
    private static final String REQUEST_ID = "0123456789abcdef0123456789abcdef";
    private static final String SECOND_REQUEST_ID = "fedcba9876543210fedcba9876543210";
    private EmbeddedDatabase db;
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager tx;
    private TaskQueueServiceImpl queueTarget;
    private TaskQueueService queue;
    private OrderService orders;
    private UserServiceImpl users;
    private OrderPurchaseTaskHandler purchaseHandler;
    private MockMvc mvc;
    private RedeemCodeService codes;
    private PackagePlan plan;
    private PackagePlanService plans;

    @BeforeEach
    void setUp() throws Exception {
        db = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName(UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER").build();
        jdbc = new JdbcTemplate(db);
        tx = new DataSourceTransactionManager(db);
        String schema = Files.readString(Path.of("..", "database", "install.sql"));
        for (String table : List.of("user", "orders", "task_queue", "task_queue_node")) {
            int start = schema.indexOf("CREATE TABLE `" + table + "` (");
            int end = schema.indexOf(") ENGINE=InnoDB", start);
            jdbc.execute(schema.substring(start, end).replace("`id` int(10) NOT NULL",
                    "`id` BIGINT AUTO_INCREMENT PRIMARY KEY").replace(" STORED", "") + ")");
        }
        jdbc.execute("CREATE UNIQUE INDEX order_number ON orders(order_no)");
        jdbc.execute("CREATE UNIQUE INDEX task_key ON task_queue(task_type, dedup_key)");
        jdbc.update("INSERT INTO user (id,user,pwd,role_id,flow,flow_reset_time,num,created_time,status,wallet_balance,package_id) "
                + "VALUES (5,'fixture','unused',1,1,-1,10,0,1,30.00,7)");

        var config = new MybatisConfiguration();
        for (Class<?> mapper : List.of(OrderMapper.class, UserMapper.class, TaskQueueMapper.class, TaskQueueNodeMapper.class)) {
            config.addMapper(mapper);
        }
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(db);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());

        users = new UserServiceImpl();
        ReflectionTestUtils.setField(users, "baseMapper", session.getMapper(UserMapper.class));
        queueTarget = spy(new TaskQueueServiceImpl());
        ReflectionTestUtils.setField(queueTarget, "transactionTemplate", new TransactionTemplate(tx));
        ReflectionTestUtils.setField(queueTarget, "taskErrorLogService", mock(TaskErrorLogService.class));
        ReflectionTestUtils.setField(queueTarget, "baseMapper", session.getMapper(TaskQueueMapper.class));
        var queueNodes = new TaskQueueNodeServiceImpl();
        ReflectionTestUtils.setField(queueNodes, "baseMapper", session.getMapper(TaskQueueNodeMapper.class));
        ReflectionTestUtils.setField(queueTarget, "taskQueueNodeService", queueNodes);
        queue = transactional(queueTarget, TaskQueueService.class);

        plan = new PackagePlan();
        plan.setId(7L);
        plan.setName("fixture");
        plan.setPrice(new BigDecimal("10.00"));
        plan.setType(PackagePlan.TYPE_DAILY);
        plan.setDurationDays(30);
        plans = mock(PackagePlanService.class);
        when(plans.getById(7L)).thenReturn(plan);
        when(plans.lockPlan(7L)).thenReturn(plan);

        codes = mock(RedeemCodeService.class);
        var orderTarget = new OrderServiceImpl();
        ReflectionTestUtils.setField(orderTarget, "baseMapper", session.getMapper(OrderMapper.class));
        ReflectionTestUtils.setField(orderTarget, "userService", users);
        ReflectionTestUtils.setField(orderTarget, "packagePlanService", plans);
        ReflectionTestUtils.setField(orderTarget, "redeemCodeService", codes);
        ReflectionTestUtils.setField(orderTarget, "taskQueueService", queue);
        ReflectionTestUtils.setField(orderTarget, "forwardService", mock(ForwardService.class));
        ReflectionTestUtils.setField(orderTarget, "transactionTemplate", new TransactionTemplate(tx));
        orders = transactional(orderTarget, OrderService.class);

        purchaseHandler = new OrderPurchaseTaskHandler();
        ReflectionTestUtils.setField(purchaseHandler, "userService", users);
        ReflectionTestUtils.setField(purchaseHandler, "orderService", orders);
        ReflectionTestUtils.setField(queueTarget, "taskHandlers", List.of(purchaseHandler));
        ReflectionTestUtils.invokeMethod(queueTarget, "initHandlerMap");
        var controller = new OrderController();
        ReflectionTestUtils.setField(controller, "orderService", orders);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        ReflectionTestUtils.setField(JwtUtil.class, "SECRET_KEY", "local-reproduction-only");
    }

    private <T> T transactional(T target, Class<T> type) {
        var factory = new ProxyFactory(target);
        factory.addAdvice(new TransactionInterceptor(tx, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }

    @AfterEach
    void tearDown() {
        if (queueTarget != null) ReflectionTestUtils.invokeMethod(queueTarget, "shutdownDispatchExecutor");
        if (db != null) db.shutdown();
    }


    @Test
    void manualWalletOrderRequiresConfirmationAndReplaysEvenAfterArchive() throws Exception {
        jdbc.update("UPDATE user SET wallet_balance=66 WHERE id=5");
        String entry = "{\"userId\":5,\"amount\":1,\"info\":\"adjustment\"";
        String response = submit("/api/v1/order/manualPreview", entry + "}", 0)
                .andExpect(jsonPath("$.data.userName").value("fixture"))
                .andExpect(jsonPath("$.data.before").value("66"))
                .andExpect(jsonPath("$.data.after").value("67"))
                .andReturn().getResponse().getContentAsString();
        String requestId = com.jayway.jsonpath.JsonPath.read(response, "$.data.requestId");
        String confirmed = entry + ",\"expectedBalance\":\"66\",\"requestId\":\"" + requestId + "\"}";
        submit("/api/v1/order/manualCreate", entry + "}", -1);
        assertEquals(new BigDecimal("66.00"), balance());
        submit("/api/v1/order/manualCreate", confirmed, 0);
        assertEquals(new BigDecimal("67.00"), balance());
        Long id = jdbc.queryForObject("SELECT id FROM orders WHERE type='wallet_manual'", Long.class);
        assertTrue(orders.updateOrderStatus(id, 2).getCode() != 0);
        assertEquals(0, orders.batchDeleteOrders(List.of(id)).getCode());
        submit("/api/v1/order/manualCreate", confirmed, 0);
        submit("/api/v1/order/manualCreate", confirmed.replace("adjustment", "changed"), -1);
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE status=0", Integer.class));
        assertEquals(new BigDecimal("67.00"), balance());
    }

    @Test
    void walletAdjustmentsRespectCurrentBalanceAndPendingRecharges() throws Exception {
        String request = "{\"userId\":5,\"expectedBalance\":30,\"requestId\":\"" + UUID.randomUUID() + "\",\"amount\":";
        String url = "/api/v1/order/manualCreate";
        submit(url, request + "-30.01}", -1);
        submit(url, request + "0}", -1);
        submit(url, request.replace(":30,", ":31,") + "1}", -1);
        jdbc.update("INSERT INTO orders (order_no,user_id,type,created_time,order_status,amount,status) VALUES "
                + "('pending',5,'recharge',1,0,99999969.99,0)");
        submit(url, request + "0.01}", -1);
        assertEquals(new BigDecimal("30.00"), balance());
        submit(url, request + "-30}", 0);
        assertEquals(new BigDecimal("0.00"), balance());
    }

    @Test
    void commissionPreviewExcludesPendingAndCancelledOrdersAndAllowsExactDeduction() throws Exception {
        jdbc.update("INSERT INTO orders (order_no,user_id,type,created_time,order_status,amount) VALUES "
                + "('paid',5,'invite_commission',1,1,49),('pending',5,'invite_commission',2,0,10),"
                + "('cancelled',5,'invite_commission',3,2,10),('other',6,'invite_commission',4,1,10)");
        String body = "{\"userId\":5,\"amount\":1";
        submit("/api/v1/order/invite/preview", body + "}", 0)
                .andExpect(jsonPath("$.data.before").value("49"))
                .andExpect(jsonPath("$.data.after").value("50"));
        submit("/api/v1/order/invite/manualCreate", body + ",\"expectedBalance\":\"49\"}", 0);
        submit("/api/v1/order/invite/list", "{}", 0)
                .andExpect(jsonPath("$.data[0].userName").value("fixture"))
                .andExpect(jsonPath("$.data[0].info").value(""));
        submit("/api/v1/order/invite/manualCreate", body.replace(":1", ":-50") + ",\"expectedBalance\":\"50\"}", 0);
        submit("/api/v1/order/invite/preview", body + "}", 0)
                .andExpect(jsonPath("$.data.before").value("0"));
    }

    @Test
    void inviteLedgerOnlyListsAndArchivesInviteOrdersWithoutChangingWallet() throws Exception {
        jdbc.update("INSERT INTO orders (id,order_no,user_id,type,created_time) VALUES "
                + "(1,'regular',5,'manual',1),(2,'commission',5,'invite_commission',2)");
        jdbc.update("UPDATE orders SET amount=49 WHERE id=2");
        String body = "{\"userId\":5,\"info\":\"adjustment\",\"amount\":-2.35";
        submit("/api/v1/order/invite/preview", body + "}", 0)
                .andExpect(jsonPath("$.data.userName").value("fixture"))
                .andExpect(jsonPath("$.data.before").value("49"))
                .andExpect(jsonPath("$.data.after").value("46.65"));
        submit("/api/v1/order/invite/manualCreate", body + "}", -1);
        submit("/api/v1/order/invite/manualCreate", body + ",\"expectedBalance\":49}", 0);
        submit("/api/v1/order/invite/manualCreate", body + ",\"expectedBalance\":49}", -1);
        submit("/api/v1/order/invite/list", "{}", 0)
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].type").value("invite_manual"))
                .andExpect(jsonPath("$.data[0].amount").value(-2.35))
                .andExpect(jsonPath("$.data[1].type").value("invite_commission"));
        submit("/api/v1/order/invite/batchDelete", "[1,2,3]", 0);
        submit("/api/v1/order/invite/list", "{}", 0).andExpect(jsonPath("$.data.length()").value(0));
        submit("/api/v1/order/invite/preview", body + "}", 0)
                .andExpect(jsonPath("$.data.before").value("46.65"));
        submit("/api/v1/order/invite/manualCreate", body.replace("-2.35", "-46.66") + ",\"expectedBalance\":46.65}", -1);
        assertEquals(1, jdbc.queryForObject("SELECT status FROM orders WHERE id=1", Integer.class));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE status=0", Integer.class));
        assertEquals(new BigDecimal("30.00"), balance());
    }

    @Test
    void replayReturnsOriginalOrderAfterQueueCleanupAndArchiving() throws Exception {
        queue.wakePendingTasks();
        submit("/api/v1/order/purchase", "{\"packageId\":7}", -1);
        assertEquals(new BigDecimal("30.00"), balance());
        submit("/api/v1/order/purchase", "{\"packageId\":7,\"requestId\":\"" + REQUEST_ID + "\"}", 0);
        assertEquals(new BigDecimal("20.00"), balance());
        assertEquals(List.of("QP5-" + REQUEST_ID), orderNumbers());

        jdbc.update("DELETE FROM task_queue WHERE status = 'SUCCESS'");
        long orderId = jdbc.queryForObject("SELECT id FROM orders", Long.class);
        assertEquals(0, orders.batchDeleteOrders(List.of(orderId)).getCode());
        assertEquals(0, jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", Integer.class, orderId));

        submit("/api/v1/order/purchase", "{\"packageId\":7,\"requestId\":\"" + REQUEST_ID + "\"}", 0);
        submit("/api/v1/order/purchase", "{\"packageId\":8,\"requestId\":\"" + REQUEST_ID + "\"}", -1);
        assertEquals(new BigDecimal("20.00"), balance());
        assertEquals(1, orderNumbers().size());

        String anotherBrowser = "{\"packageId\":7,\"requestId\":\"" + SECOND_REQUEST_ID + "\"}";
        submit("/api/v1/order/purchase", anotherBrowser, 409)
                .andExpect(jsonPath("$.data.previousOrderNo").value("QP5-" + REQUEST_ID));
        assertEquals(new BigDecimal("20.00"), balance());

        String confirmed = withReceipt(anotherBrowser, "QP5-" + REQUEST_ID);
        submit("/api/v1/order/purchase", confirmed, 0);
        submit("/api/v1/order/purchase", confirmed, 0);
        assertEquals(new BigDecimal("10.00"), balance());
        assertEquals(2, orderNumbers().size());
    }

    @Test
    void archivingKeepsTheReceiptForAnOlderAlreadyChargedPendingTask() throws Exception {
        Long id = queue.enqueue(OrderPurchaseTaskHandler.TASK_TYPE, "5:legacy", "{\"userId\":5,\"packageId\":7}", List.of(), null);
        assertEquals(0, purchaseHandler.handle(queue.getById(id)).getCode());
        assertEquals("PENDING", queue.getById(id).getStatus());
        assertEquals(new BigDecimal("20.00"), balance());

        long orderId = jdbc.queryForObject("SELECT id FROM orders", Long.class);
        assertEquals(0, orders.batchDeleteOrders(List.of(orderId)).getCode());
        queue.wakePendingTasks();
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (!"SUCCESS".equals(queue.getById(id).getStatus()) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals("SUCCESS", queue.getById(id).getStatus());
        assertEquals(List.of("QP" + id), orderNumbers());
        assertEquals(new BigDecimal("20.00"), balance());
    }

    @Test
    void aFailedQueueAcknowledgementRollsBackThePurchase() throws Exception {
        doReturn(false).when(queueTarget).update(argThat(wrapper ->
                wrapper instanceof UpdateWrapper<?> update && update.getSqlSet().contains("completed_time")));
        queue.wakePendingTasks();
        submit("/api/v1/order/purchase", "{\"packageId\":7,\"requestId\":\"" + REQUEST_ID + "\"}", -1);

        assertEquals(new BigDecimal("30.00"), balance());
        assertTrue(orderNumbers().isEmpty());
    }

    @Test
    void replayingBalanceRedemptionWithAnExhaustedCodeReturnsTheOriginalCredit() throws Exception {
        var code = new RedeemCode();
        code.setId(10L);
        code.setType("balance");
        code.setAmount(new BigDecimal("5.00"));
        code.setUsesRemaining(1);
        when(codes.findByCode("fixture-credit")).thenReturn(code, (RedeemCode) null);
        when(codes.consumeRedeemCode(10L)).thenReturn(true);

        String body = "{\"redeemCode\":\"fixture-credit\",\"requestId\":\"" + REQUEST_ID + "\"}";
        submit("/api/v1/order/redeem", body, 0);
        submit("/api/v1/order/redeem", body, 0);

        assertEquals(new BigDecimal("35.00"), balance());
        assertEquals(List.of("QP5-" + REQUEST_ID), orderNumbers());
        verify(codes).consumeRedeemCode(10L);
    }

    @Test
    void recentlyRenewedOneDayPlanDoesNotQualifyForTheNextScanOrAnOldQueuedAttempt() throws Exception {
        plan.setDurationDays(1);
        long expiredAt = System.currentTimeMillis() - 60_000;
        var renewal = enableRenewal(expiredAt);
        queue.wakePendingTasks();
        renewal.autoRenew();
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (jdbc.queryForObject("SELECT COUNT(*) FROM task_queue WHERE status = 'SUCCESS'", Integer.class) == 0
                && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(new BigDecimal("20.00"), balance());

        renewal.autoRenew();
        long currentExpiry = users.getById(5L).getExpTime();
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM task_queue", Integer.class));
        assertEquals(null, orders.renewPackageForUser(5L, 7L, currentExpiry, false).getData());
        assertEquals(new BigDecimal("20.00"), balance());
        assertEquals(1, orderNumbers().size());
    }

    @Test
    void anAutomaticRenewalInvalidatesBothNewAndQueuedManualConfirmationsOfTheOldPeriod() throws Exception {
        long expiredAt = System.currentTimeMillis() - 60_000;
        enableRenewal(expiredAt);
        String previousState = users.getById(5L).renewalState();
        queue.enqueue(OrderPurchaseTaskHandler.TASK_TYPE, "5:" + REQUEST_ID,
                "{\"userId\":5,\"packageId\":7,\"requestId\":\"" + REQUEST_ID + "\",\"renewalState\":\"" + previousState + "\"}",
                List.of(), null);
        assertEquals(new BigDecimal("10.00"), orders.renewPackageForUser(5L, 7L, expiredAt, false).getData());

        submit("/api/v1/order/purchase", confirmation(SECOND_REQUEST_ID, previousState), 409);
        submit("/api/v1/order/purchase", confirmation(REQUEST_ID, previousState), 409);
        assertEquals(new BigDecimal("20.00"), balance());
        assertEquals(1, orderNumbers().size());

        String refreshed = users.getById(5L).renewalState();
        submit("/api/v1/order/purchase", confirmation(SECOND_REQUEST_ID, refreshed), 409)
                .andExpect(jsonPath("$.data.previousOrderNo").value(orderNumbers().getFirst()));
        String confirmed = withReceipt(confirmation(SECOND_REQUEST_ID, refreshed), orderNumbers().getFirst());
        submit("/api/v1/order/purchase", confirmed, 0);
        submit("/api/v1/order/purchase", confirmed, 0);
        assertEquals(new BigDecimal("10.00"), balance());
        assertEquals(2, orderNumbers().size());
    }

    private AutoRenewAsync enableRenewal(long expiredAt) {
        jdbc.update("UPDATE user SET auto_renew = 1, exp_time = ? WHERE id = 5", expiredAt);
        var handler = new OrderRenewTaskHandler();
        ReflectionTestUtils.setField(handler, "userService", users);
        ReflectionTestUtils.setField(handler, "orderService", orders);
        ReflectionTestUtils.setField(handler, "notificationUtil", mock(NotificationUtil.class));
        ReflectionTestUtils.setField(queueTarget, "taskHandlers", List.of(purchaseHandler, handler));
        ReflectionTestUtils.invokeMethod(queueTarget, "initHandlerMap");
        var renewal = new AutoRenewAsync();
        ReflectionTestUtils.setField(renewal, "userService", users);
        ReflectionTestUtils.setField(renewal, "taskQueueService", queue);
        ReflectionTestUtils.setField(renewal, "packagePlanService", plans);
        return renewal;
    }

    private static String confirmation(String requestId, String state) {
        return "{\"packageId\":7,\"requestId\":\"" + requestId + "\",\"renewalState\":\"" + state + "\"}";
    }

    private static String withReceipt(String body, String orderNo) {
        return body.substring(0, body.length() - 1) + ",\"previousOrderNo\":\"" + orderNo + "\"}";
    }

    private ResultActions submit(String path, String body, int code) throws Exception {
        String token = JwtUtil.generateToken(users.getById(5L));
        return mvc.perform(post(path).header("Authorization", token).contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.data.pending").doesNotExist());
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("SELECT wallet_balance FROM user WHERE id = 5", BigDecimal.class);
    }

    private List<String> orderNumbers() {
        return jdbc.queryForList("SELECT order_no FROM orders ORDER BY id", String.class);
    }
}
