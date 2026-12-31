package com.admin.common.utils;

import com.admin.common.lang.R;
import com.admin.entity.Node;
import com.alibaba.fastjson.JSONObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 状态页仅需要节点摘要、分组和性能指标，不下发设备地址或连接配置。 */
public final class NodeProbeView {
    private NodeProbeView() {}

    private static final Set<String> METRICS = Set.of(
            "uptime", "sampled_at_ms", "boot_time", "cpu_usage", "cpu_model",
            "os_name", "os_version", "kernel_version", "arch", "virtualization",
            "memory_usage", "memory_total", "memory_used", "memory_available",
            "storage_usage", "storage_total", "storage_used", "storage_free",
            "bytes_received", "bytes_transmitted", "cycle_upload", "cycle_download", "cycle_start",
            "inbound_tcp_connections", "outbound_tcp_connections", "inbound_udp_connections", "outbound_udp_connections");

    public static void keepMetrics(JSONObject info) {
        info.keySet().retainAll(METRICS);
    }

    private static String retainedInfo(String raw) {
        if (raw == null) return null;
        try {
            JSONObject info = JSONObject.parseObject(raw);
            if (info == null) return null;
            keepMetrics(info);
            return info.toJSONString();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    public record Summary(Long id, String name, Integer status, Integer portSta, Integer portEnd, String portRanges,
                          String retainedInfo, Long retainedUntil) {}

    public static R nodes(R response) {
        if (response.getCode() != 0) return response;
        List<?> nodes = (List<?>) response.getData();
        return R.ok(nodes.stream().map(Node.class::cast).map(node -> new Summary(
                node.getId(), node.getName(), node.getStatus(), node.getPortSta(), node.getPortEnd(), node.getPortRanges(),
                retainedInfo(node.getRetainedInfo()), node.getRetainedUntil())).toList());
    }

    private static final List<String> GROUP_FIELDS = List.of(
            "nodeId", "direction", "userGroupIds", "ownerUserId", "ratio", "remark", "hideInProbe");

    public static R groups(R response) {
        if (response.getCode() != 0) return response;
        List<?> groups = (List<?>) response.getData();
        return R.ok(groups.stream().map(item -> {
            Map<?, ?> group = (Map<?, ?>) item;
            Map<String, Object> summary = new LinkedHashMap<>();
            for (String field : GROUP_FIELDS) {
                if (group.containsKey(field)) summary.put(field, group.get(field));
            }
            return summary;
        }).toList());
    }
}
