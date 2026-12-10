package com.admin.service;

import cn.hutool.crypto.digest.DigestUtil;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class InviteTelegramVerification {
    private static final long VALIDITY_MS = 600_000L;
    private final JdbcTemplate jdbc;

    private final TransactionTemplate transactions;

    public InviteTelegramVerification(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    public void issue(String chatId, Predicate<String> send) {
        String code = UUID.randomUUID().toString().replace("-", "");
        // The upsert serializes replacements for this chat. Failed delivery restores the previous hash and expiry.
        transactions.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO invite_telegram_verification(chat_id,code_hash,expires_at) VALUES (?,?,?) "
                    + "ON DUPLICATE KEY UPDATE code_hash=VALUES(code_hash), expires_at=VALUES(expires_at)",
                    chatId, DigestUtil.sha256Hex(code), System.currentTimeMillis() + VALIDITY_MS);
            if (!send.test(code)) status.setRollbackOnly();
        });
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public String consume(String code) {
        if (code == null || !code.matches("[a-f0-9]{32}")) return null;
        String hash = DigestUtil.sha256Hex(code);
        List<String> chats = jdbc.queryForList("SELECT chat_id FROM invite_telegram_verification "
                + "WHERE code_hash=? AND expires_at>? FOR UPDATE", String.class, hash, System.currentTimeMillis());
        if (chats.isEmpty()) return null;
        jdbc.update("DELETE FROM invite_telegram_verification WHERE code_hash=?", hash);
        return chats.get(0);
    }

    @Scheduled(fixedDelay = VALIDITY_MS)
    public void removeExpired() {
        jdbc.update("DELETE FROM invite_telegram_verification WHERE expires_at<=?", System.currentTimeMillis());
    }
}
