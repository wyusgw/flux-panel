package com.admin.common.dto;

import com.admin.common.utils.AESCrypto;
import com.admin.entity.Node;
import com.admin.service.impl.NodeServiceImpl;
import com.alibaba.fastjson.JSONObject;

import java.util.Objects;

public record NodeSettingsSnapshot(long revision, String proxy, int http, int tls, int socks, int ss) {

    public static NodeSettingsSnapshot from(Node node) {
        return new NodeSettingsSnapshot(Objects.requireNonNullElse(node.getSettingsRevision(), 0L),
                Objects.toString(node.getProxy(), ""), Objects.requireNonNullElse(node.getHttp(), 0),
                Objects.requireNonNullElse(node.getTls(), 0), Objects.requireNonNullElse(node.getSocks(), 0),
                Objects.requireNonNullElse(node.getSs(), 0));
    }

    public JSONObject commandPayload() {
        JSONObject request = new JSONObject();
        request.put("revision", revision);
        request.put("proxy", proxy);
        request.put("http", http);
        request.put("tls", tls);
        request.put("socks", socks);
        request.put("ss", ss);
        return request;
    }

    public static NodeSettingsSnapshot decode(String header, String nodeSecret) {
        if (header == null || header.length() > 2048 || nodeSecret == null) {
            return null;
        }
        try {
            JSONObject data = JSONObject.parseObject(AESCrypto.create(nodeSecret).decryptString(header));
            Long revision = data.getLong("revision");
            String proxy = data.getString("proxy");
            if (revision == null || revision < 0 || proxy == null || NodeServiceImpl.validateProxy(proxy) != null) {
                return null;
            }
            return new NodeSettingsSnapshot(revision, proxy, flag(data, "http"), flag(data, "tls"),
                    flag(data, "socks"), flag(data, "ss"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int flag(JSONObject data, String name) {
        Integer value = data.getInteger(name);
        if (value == null || (value != 0 && value != 1)) {
            throw new IllegalArgumentException("invalid protocol flag");
        }
        return value;
    }
}
