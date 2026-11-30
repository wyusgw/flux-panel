package com.admin.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

@Service
public class TrafficSpoolAliases {
    private final JdbcTemplate jdbc;

    public TrafficSpoolAliases(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void remember(Long nodeId, String address, String secret) {
        if (address == null || !address.matches("[A-Za-z0-9.\\-:\\[\\]]{1,255}") || secret == null) {
            return;
        }
        String uploadUrl = "http://" + address + "/flow/upload?secret=" + secret;
        jdbc.update("INSERT INTO node_traffic_spool_alias (node_id, spool_id) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE spool_id = spool_id", nodeId, fingerprint(uploadUrl));
    }

    public void rememberPreviousToken(Long nodeId, String secret) {
        jdbc.update("INSERT INTO node_traffic_spool_token (node_id, token_fingerprint) VALUES (?, ?) "
                + "ON DUPLICATE KEY UPDATE token_fingerprint = token_fingerprint", nodeId, fingerprint(secret));
    }

    public List<String> previousTokens(Long nodeId) {
        return jdbc.queryForList("SELECT token_fingerprint FROM node_traffic_spool_token WHERE node_id = ?",
                String.class, nodeId);
    }

    public static String fingerprint(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public List<String> list(Long nodeId) {
        return jdbc.queryForList("SELECT spool_id FROM node_traffic_spool_alias WHERE node_id = ?", String.class, nodeId);
    }
}
