package com.admin.service;

import com.admin.entity.Order;
import com.admin.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class InviteSettlementTest {
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private InviteCommissionService commissions;
    private InviteTelegramVerification verification;
    private final User payer = new User();

    @BeforeEach
    void setUp() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:invite" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        commissions = new InviteCommissionService(jdbc, tx);
        verification = new InviteTelegramVerification(jdbc, tx);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY, `user` VARCHAR(50), wallet_balance DECIMAL(20,2), updated_time BIGINT)");
        jdbc.execute("CREATE TABLE orders(id BIGINT AUTO_INCREMENT PRIMARY KEY, order_no VARCHAR(64) UNIQUE, user_id BIGINT, "
                + "user_name VARCHAR(50), type VARCHAR(50), display_name VARCHAR(100), info VARCHAR(500), amount DECIMAL(10,2), "
                + "order_status INT, created_time BIGINT, updated_time BIGINT, paid_time BIGINT, status INT)");
        jdbc.execute("CREATE TABLE invite_telegram_verification(chat_id VARCHAR(32) PRIMARY KEY,code_hash CHAR(64) UNIQUE,expires_at BIGINT)");
        jdbc.update("INSERT INTO `user` VALUES (10,'inviter',0,0)");
        payer.setId(20L);
        payer.setInviterId(10L);
    }

    private void settle(long id, boolean recurring) {
        Order order = new Order();
        order.setId(id);
        order.setOrderNo("R-" + id);
        order.setAmount(new BigDecimal("24.95"));
        order.setPayAmount(new BigDecimal("28.00"));
        tx.executeWithoutResult(s -> commissions.accrue(payer, order, "10", recurring, 100L));
    }

    private BigDecimal balance() {
        return jdbc.queryForObject("SELECT wallet_balance FROM `user` WHERE id=10", BigDecimal.class);
    }

    @Test
    void creditsPrincipalOncePerOrderAndPreservesFirstCommissionAfterArchive() {
        settle(1, false);
        jdbc.update("UPDATE orders SET status=0");
        settle(2, false);
        assertEquals(new BigDecimal("2.50"), balance());
        settle(2, true);
        settle(2, true);
        assertEquals(new BigDecimal("5.00"), balance());
    }

    @Test
    void reservationsDeferCommissionAndRetryDoesNotPayTwice() {
        jdbc.update("INSERT INTO orders(order_no,user_id,type,amount,order_status) VALUES ('reserved',10,'recharge',99999999.99,0)");
        settle(1, false);
        settle(2, false);
        assertEquals(new BigDecimal("0.00"), balance());
        jdbc.update("UPDATE orders SET order_status=2 WHERE order_no='reserved'");
        commissions.settlePending();
        commissions.settlePending();
        assertEquals(new BigDecimal("2.50"), balance());
    }

    private String issueCode(boolean delivered) {
        var attempted = new AtomicReference<String>();
        verification.issue("42", code -> {
            attempted.set(code);
            return delivered;
        });
        return attempted.get();
    }

    @Test
    void failedDeliveryKeepsThePreviouslyDeliveredCodeAndExpiry() {
        String old = issueCode(true);
        long expiry = jdbc.queryForObject("SELECT expires_at FROM invite_telegram_verification", Long.class);
        String failed = issueCode(false);
        assertEquals(expiry, jdbc.queryForObject("SELECT expires_at FROM invite_telegram_verification", Long.class));
        tx.executeWithoutResult(status -> {
            assertNull(verification.consume(failed));
            assertEquals("42", verification.consume(old));
        });
        issueCode(false);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM invite_telegram_verification", Integer.class));
    }

    private void addPending(int first, int last) {
        for (int i = first; i <= last; i++) {
            jdbc.update("INSERT INTO orders(order_no,user_id,type,amount,order_status) VALUES (?,10,'invite_commission',1,0)", "pending-" + i);
        }
    }

    @Test
    void olderReceiptsAreRetriedEvenWhenAnotherFullBatchArrivesEachMinute() {
        jdbc.update("UPDATE `user` SET wallet_balance=99999999.99 WHERE id=10");
        addPending(1, 101);
        commissions.settlePending();
        addPending(102, 201);
        commissions.settlePending();
        jdbc.update("UPDATE `user` SET wallet_balance=0 WHERE id=10");
        addPending(202, 301);
        commissions.settlePending();
        assertEquals(1, jdbc.queryForObject("SELECT order_status FROM orders WHERE order_no='pending-1'", Integer.class));
        assertEquals(new BigDecimal("100.00"), balance());
    }

    @Test
    void onlyLatestTelegramCodeWorksAndRegistrationRollbackRestoresIt() {
        String old = issueCode(true);
        String code = issueCode(true);
        tx.executeWithoutResult(status -> {
            assertNull(verification.consume(old));
            assertEquals("42", verification.consume(code));
            status.setRollbackOnly();
        });
        tx.executeWithoutResult(status -> {
            assertEquals("42", verification.consume(code));
            assertNull(verification.consume(code));
        });
        String expired = issueCode(true);
        jdbc.update("UPDATE invite_telegram_verification SET expires_at=0");
        tx.executeWithoutResult(status -> assertNull(verification.consume(expired)));
    }
}
