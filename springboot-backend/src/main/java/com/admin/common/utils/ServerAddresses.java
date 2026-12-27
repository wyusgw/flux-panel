package com.admin.common.utils;

import cn.hutool.core.lang.Validator;
import com.admin.entity.Tunnel;

import java.net.IDN;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** 每个节点保存一组主机名或 IP，端口由转发规则提供。 */
public final class ServerAddresses {
    private ServerAddresses() {}

    public static List<String> hosts(String value) {
        if (value == null) return Collections.emptyList();
        return Arrays.stream(value.split("[,，\\r\\n]+"))
                .map(String::trim).filter(s -> !s.isEmpty())
                .map(s -> s.startsWith("[") && s.endsWith("]") && s.contains(":")
                        ? s.substring(1, s.length() - 1) : s)
                .distinct().collect(Collectors.toList());
    }

    public static String normalize(String value) {
        if (value == null || value.trim().isEmpty()) return value;
        List<String> hosts = hosts(value);
        if (hosts.isEmpty()) throw new IllegalArgumentException("请填写服务器 IP 或域名");
        for (String host : hosts) {
            if (Validator.isIpv4(host) || Validator.isIpv6(host)) continue;
            try {
                String ascii = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES);
                if (ascii.length() <= 253 && !ascii.matches("[0-9.]+")) continue;
            } catch (IllegalArgumentException ignored) {
                // 统一返回表单可读的错误。
            }
            throw new IllegalArgumentException("服务器 IP 或域名格式错误，请勿填写协议或端口：" + host);
        }
        return String.join(",", hosts);
    }

    /** 同一节点的地址保留在同一组，不能与下一级备用出口混合轮询。 */
    public static String endpoints(String value, int port) {
        return hosts(value).stream().map(host -> (host.contains(":") ? "[" + host + "]" : host) + ":" + port)
                .collect(Collectors.joining(","));
    }

    static int retries(Tunnel tunnel) {
        int count = ExitFailover.allOutIps(tunnel).stream().mapToInt(group -> hosts(group).size()).sum();
        return Math.max(0, count - 1);
    }
}
