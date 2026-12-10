package com.admin.service;

import com.admin.entity.Order;
import com.admin.entity.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

@Service
public class InviteCommissionService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private long retryCursor;
    private long retryThroughId;

    public InviteCommissionService(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    // The recharge settlement holds the invitee row lock until both receipts commit.
    @Transactional(propagation = Propagation.MANDATORY)
    public void accrue(User invitee, Order source, String percent, boolean recurring, long now) {
        Long owner = invitee.getInviterId();
        if (owner == null || owner.equals(invitee.getId()) || percent == null
                || !percent.matches("[0-9]{1,3}(?:[.][0-9]{1,2})?")) return;
        BigDecimal rate = new BigDecimal(percent);
        if (rate.signum() == 0 || rate.compareTo(BigDecimal.valueOf(100)) > 0) return;
        BigDecimal amount = source.getAmount().multiply(rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() == 0) return;

        List<String> owners = jdbc.queryForList("SELECT `user` FROM `user` WHERE id=? FOR UPDATE", String.class, owner);
        if (owners.isEmpty()) return;
        String prefix = "IC-" + invitee.getId() + "-";
        String receipt = prefix + source.getId();
        // Current read includes archived and pending commissions, even after waiting for another callback.
        String condition = recurring ? "order_no=?" : "order_no LIKE ?";
        if (!jdbc.queryForList("SELECT id FROM orders WHERE " + condition + " LIMIT 1 FOR UPDATE",
                Long.class, recurring ? receipt : prefix + "%").isEmpty()) return;
        jdbc.update("INSERT INTO orders(order_no,user_id,user_name,type,display_name,info,amount,"
                + "order_status,created_time,updated_time,status) "
                + "VALUES (?,?,?,'invite_commission','邀请返佣',?,?,0,?,?,1)",
                receipt, owner, owners.get(0), "充值订单 " + source.getOrderNo() + "，返佣比例 " + percent + "%", amount, now, now);
        settle(owner, receipt, now);
    }

    private void settle(long owner, String receipt, long now) {
        List<BigDecimal> wallets = jdbc.queryForList("SELECT wallet_balance FROM `user` WHERE id=? FOR UPDATE", BigDecimal.class, owner);
        List<BigDecimal> amounts = jdbc.queryForList("SELECT amount FROM orders WHERE order_no=? "
                + "AND type='invite_commission' AND order_status=0 FOR UPDATE", BigDecimal.class, receipt);
        if (amounts.isEmpty()) return;
        if (wallets.isEmpty()) {
            jdbc.update("UPDATE orders SET order_status=2,updated_time=? WHERE order_no=?", now, receipt);
            return;
        }
        BigDecimal amount = amounts.get(0);
        List<BigDecimal> reserved = jdbc.queryForList("SELECT amount FROM orders WHERE user_id=? "
                + "AND type='recharge' AND order_status=0 FOR UPDATE", BigDecimal.class, owner);
        BigDecimal committed = reserved.stream().reduce(wallets.get(0), BigDecimal::add);
        if (committed.add(amount).compareTo(User.WALLET_LIMIT) > 0) return;
        jdbc.update("UPDATE `user` SET wallet_balance=wallet_balance+?,updated_time=? WHERE id=?", amount, now, owner);
        jdbc.update("UPDATE orders SET order_status=1,paid_time=?,updated_time=? WHERE order_no=?", now, now, receipt);
    }

    // Wallet capacity can be reserved by unpaid recharges. Retain the commission and retry after capacity frees up.
    @Scheduled(fixedDelay = 60000)
    public void settlePending() {
        record Pending(long id, long owner, String receipt) {}
        // Freeze the end of each pass so newer receipts cannot postpone revisiting older ones.
        if (retryCursor == 0) {
            Long newest = jdbc.queryForObject("SELECT MAX(id) FROM orders WHERE type='invite_commission' AND order_status=0", Long.class);
            if (newest == null) return;
            retryThroughId = newest;
        }
        List<Pending> rows = jdbc.query("SELECT id,user_id,order_no FROM orders WHERE type='invite_commission' "
                + "AND order_status=0 AND id>? AND id<=? ORDER BY id LIMIT 100",
                (rs, n) -> new Pending(rs.getLong(1), rs.getLong(2), rs.getString(3)), retryCursor, retryThroughId);
        for (Pending row : rows) {
            retryCursor = row.id();
            transactions.executeWithoutResult(status -> settle(row.owner(), row.receipt(), System.currentTimeMillis()));
        }
        if (rows.size() < 100 || retryCursor >= retryThroughId) retryCursor = 0;
    }
}
