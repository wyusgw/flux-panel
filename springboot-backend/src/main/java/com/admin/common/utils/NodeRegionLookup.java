package com.admin.common.utils;

import cn.hutool.http.HttpUtil;
import com.admin.entity.Node;
import com.alibaba.fastjson.JSONObject;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** 仅用节点上报的公网 IP 查询地区，页面只接收国家代码。 */
@Slf4j
@Component
public class NodeRegionLookup {

    private static final String LOOKUP_URL = "https://ipwho.is/";
    private static final int LOOKUP_TIMEOUT_MS = 4000;
    private static final long SUCCESS_TTL_MS = 24L * 60 * 60 * 1000;
    private static final long FAILURE_TTL_MS = 10L * 60 * 1000;

    /** 两位国家代码（小写），查不到时为空串 */
    private final Map<String, Cached<String>> countryByIp = new ConcurrentHashMap<>();
    private final ExecutorService lookupExecutor = Executors.newFixedThreadPool(8, runnable -> {
        Thread thread = new Thread(runnable, "node-region-lookup");
        thread.setDaemon(true);
        return thread;
    });

    /** 整批查询最多等这么久；没查完的节点本次返回空，后台继续查完并缓存，下次打开页面就有 */
    private static final long BATCH_DEADLINE_MS = 8000;

    /** 测试时替换：查询某个 IP 的国家代码（大小写均可），查不到返回 null */
    Function<String, String> countryFetcher = NodeRegionLookup::fetchCountry;

    private static final class Cached<T> {
        final T value;
        final long expiresAt;

        Cached(T value, long ttl) {
            this.value = value;
            this.expiresAt = System.currentTimeMillis() + ttl;
        }

        boolean fresh() {
            return System.currentTimeMillis() < expiresAt;
        }
    }

    /** 一批节点并行查询，返回 节点 ID → {"v4", "v6"} */
    public Map<Long, Map<String, String>> regionsOf(List<Node> nodes) {
        Map<Long, Future<Map<String, String>>> futures = new LinkedHashMap<>();
        for (Node node : nodes) {
            futures.put(node.getId(), lookupExecutor.submit(() -> regionsOf(node)));
        }
        long deadline = System.currentTimeMillis() + BATCH_DEADLINE_MS;
        Map<Long, Map<String, String>> result = new LinkedHashMap<>();
        for (Map.Entry<Long, Future<Map<String, String>>> entry : futures.entrySet()) {
            try {
                long wait = Math.max(0, deadline - System.currentTimeMillis());
                result.put(entry.getKey(), entry.getValue().get(wait, TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                Map<String, String> empty = new LinkedHashMap<>();
                empty.put("v4", null);
                empty.put("v6", null);
                result.put(entry.getKey(), empty);
            }
        }
        return result;
    }

    /** 节点的 IPv4 / IPv6 地区：{"v4": "us", "v6": "jp"}，查不到的为 null */
    public Map<String, String> regionsOf(Node node) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("v4", null);
        result.put("v6", null);
        for (String host : ServerAddresses.hosts(node.getPublicIps())) {
            boolean ipv6 = host.contains(":");
            InetAddress address = publicLiteral(host, ipv6);
            if (address != null) result.put(ipv6 ? "v6" : "v4", countryOf(address.getHostAddress()));
        }
        return result;
    }

    static String publicIps(String ipv4, String ipv6) {
        List<String> ips = new ArrayList<>(2);
        if (publicLiteral(ipv4, false) != null) ips.add(ipv4);
        if (publicLiteral(ipv6, true) != null) ips.add(ipv6);
        return String.join(",", ips);
    }

    private static InetAddress publicLiteral(String value, boolean ipv6) {
        if (value == null || value.length() > 45) return null;
        // 仅允许对应协议族的地址字面量，避免解析节点指定的域名。
        if (ipv6 ? !value.contains(":") || !value.matches("[0-9a-fA-F:]+")
                : !value.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return null;
        try {
            InetAddress address = InetAddress.getByName(value);
            return (address instanceof Inet6Address) == ipv6 && isPublic(address) ? address : null;
        } catch (java.net.UnknownHostException ignored) {
            return null;
        }
    }

    /** 公网地址才查地区：排除内网、回环、链路本地、组播、CGNAT（100.64.0.0/10）、IPv6 唯一本地地址（fc00::/7） */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return !(first == 100 && second >= 64 && second <= 127) && first != 0;
        }
        return (b[0] & 0xfe) != 0xfc;
    }

    String countryOf(String ip) {
        Cached<String> cached = countryByIp.get(ip);
        if (cached != null && cached.fresh()) {
            return cached.value.isEmpty() ? null : cached.value;
        }
        String code = null;
        try {
            code = countryFetcher.apply(ip);
        } catch (Exception e) {
            log.info("查询 {} 的地区失败: {}", ip, e.getMessage());
        }
        String normalized = code == null || !code.trim().matches("[A-Za-z]{2}") ? "" : code.trim().toLowerCase(Locale.ROOT);
        countryByIp.put(ip, new Cached<>(normalized, normalized.isEmpty() ? FAILURE_TTL_MS : SUCCESS_TTL_MS));
        return normalized.isEmpty() ? null : normalized;
    }

    private static String fetchCountry(String ip) {
        String body = HttpUtil.get(LOOKUP_URL + ip, LOOKUP_TIMEOUT_MS);
        JSONObject json = JSONObject.parseObject(body);
        if (json == null || !json.getBooleanValue("success")) {
            return null;
        }
        return json.getString("country_code");
    }
}
