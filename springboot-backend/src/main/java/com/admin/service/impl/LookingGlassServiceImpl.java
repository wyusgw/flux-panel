package com.admin.service.impl;

import com.admin.common.dto.FluxNodeDto;
import com.admin.common.dto.LookingGlassRequestDto;
import com.admin.common.lang.R;
import com.admin.common.utils.ForwardTargetPolicy;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.Node;
import com.admin.entity.ViteConfig;
import com.admin.service.LookingGlassService;
import com.admin.service.NodeService;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>
 * Looking Glass 网络诊断服务实现：校验站点开关与节点可见性后，
 * 复用节点 Agent 已有的 TcpPing / 新增的 Traceroute WebSocket 命令完成诊断
 * </p>
 *
 * @author QAQ
 * @since 2026-09-27
 */
@Service
public class LookingGlassServiceImpl implements LookingGlassService {

    private static final int MAX_TARGET_LENGTH = 253;
    /** Traceroute/MTR 耗时较长，节点侧命令执行超时为 18 秒，这里的等待窗口需留出安全余量 */
    private static final int LONG_DIAGNOSIS_WAIT_SECONDS = 22;
    /** ICMP Ping 节点侧超时 12 秒 */
    private static final int ICMP_PING_WAIT_SECONDS = 15;
    /** DNS 查询很快，节点侧超时 8 秒 */
    private static final int DNS_QUERY_WAIT_SECONDS = 10;
    private static final Pattern IPV4_PATTERN = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");
    // 10 次连接各 2 秒，另留 DNS、连接间隔及回传时间，总计低于前端 30 秒超时。
    private static final int TCP_PING_WAIT_SECONDS = 25;
    private static final Pattern IPV6_PATTERN = Pattern.compile(
            "(?<![a-zA-Z0-9_.:%-])(?=[0-9a-fA-F.]*:)[0-9a-fA-F:.]+(?:%[a-zA-Z0-9_.-]+)?(?![a-zA-Z0-9_:%-])");

    @Autowired
    private NodeService nodeService;

    @Autowired
    private ViteConfigService viteConfigService;

    @Override
    public R run(Integer userId, Integer roleId, LookingGlassRequestDto dto) {
        boolean isAdmin = roleId != null && roleId == 0;
        if (!isAdmin) {
            ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "allow_looking_glass"));
            boolean enabled = config != null && "true".equals(config.getValue());
            if (!enabled) {
                return R.err("站点未开启 Looking Glass 诊断功能");
            }
        }

        String type = dto.getType();
        if (!"ping".equals(type) && !"traceroute".equals(type) && !"mtr".equals(type)
                && !"dns".equals(type) && !"icmp_ping".equals(type)) {
            return R.err("不支持的诊断类型");
        }

        String rawTarget = dto.getTarget() == null ? "" : dto.getTarget().trim();
        if (rawTarget.isEmpty()) {
            return R.err("请输入目标地址");
        }
        if (rawTarget.length() > MAX_TARGET_LENGTH) {
            return R.err("目标地址过长");
        }

        DiagnosisTarget target = parseTarget(rawTarget);
        if (target == null) {
            return R.err("目标地址格式不正确");
        }

        Node node = findVisibleNode(dto.getNodeId());
        if (node == null) {
            return R.err("节点不存在或无权限访问");
        }

        // 诊断同样不能用来探测节点本机和内网：TCP Ping 相当于端口扫描。-开头的地址还会被诊断命令当成参数
        if (!isAdmin) {
            ViteConfig allowPrivate = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", ForwardTargetPolicy.CONFIG_ALLOW_PRIVATE));
            String blocked = ForwardTargetPolicy.checkHost(target.host(),
                    allowPrivate != null && "true".equals(allowPrivate.getValue()), null, java.net.InetAddress::getAllByName);
            if (blocked != null) {
                return R.err(blocked.replace("不能转发到", "不能诊断"));
            }
        }

        FluxNodeDto fluxNodeResult;
        if ("ping".equals(type)) {
            JSONObject data = new JSONObject();
            data.put("ip", target.host());
            data.put("port", target.port());
            data.put("count", 10);
            data.put("timeout", 2000);
            fluxNodeResult = WebSocketServer.send_msg(node.getId(), data, "TcpPing", TCP_PING_WAIT_SECONDS);
        } else {
            JSONObject data = new JSONObject();
            data.put("host", target.host());

            switch (type) {
                case "traceroute":
                    data.put("maxHops", 20);
                    fluxNodeResult = WebSocketServer.send_msg(node.getId(), data, "Traceroute", LONG_DIAGNOSIS_WAIT_SECONDS);
                    break;
                case "mtr":
                    data.put("maxHops", 20);
                    fluxNodeResult = WebSocketServer.send_msg(node.getId(), data, "Mtr", LONG_DIAGNOSIS_WAIT_SECONDS);
                    break;
                case "dns":
                    fluxNodeResult = WebSocketServer.send_msg(node.getId(), data, "DnsQuery", DNS_QUERY_WAIT_SECONDS);
                    break;
                default:
                    fluxNodeResult = WebSocketServer.send_msg(node.getId(), data, "IcmpPing", ICMP_PING_WAIT_SECONDS);
                    break;
            }
        }

        boolean hideIp = !isAdmin && isHideIpEnabled();
        if (fluxNodeResult == null || !"OK".equals(fluxNodeResult.getMsg())) {
            String msg = fluxNodeResult != null ? fluxNodeResult.getMsg() : "节点无响应";
            return R.err(hideIp && msg != null ? maskIpAddresses(msg) : msg);
        }

        Object resultData = fluxNodeResult.getData();
        if (hideIp && resultData instanceof JSONObject) {
            maskIpAddressesInPlace((JSONObject) resultData, type);
        }

        JSONObject result = new JSONObject();
        result.put("nodeId", node.getId());
        result.put("nodeName", node.getName());
        result.put("type", type);
        result.put("target", rawTarget);
        result.put("data", resultData);
        return R.ok(result);
    }

    record DiagnosisTarget(String host, int port) {}

    static DiagnosisTarget parseTarget(String value) {
        String host = value;
        String portText = null;
        int firstColon = value.indexOf(':');
        if (value.startsWith("[")) {
            int closingBracket = value.indexOf(']');
            if (closingBracket < 0 || !isIpv6(value.substring(1, closingBracket))) {
                return null;
            }
            host = value.substring(1, closingBracket);
            if (closingBracket + 1 < value.length()) {
                if (value.charAt(closingBracket + 1) != ':') {
                    return null;
                }
                portText = value.substring(closingBracket + 2);
            }
        } else if (firstColon >= 0 && firstColon == value.lastIndexOf(':')) {
            host = value.substring(0, firstColon);
            portText = value.substring(firstColon + 1);
        }

        if (!host.matches("[a-zA-Z0-9_][a-zA-Z0-9._-]*") && !isIpv6(host)) {
            return null;
        }
        if (portText == null) {
            return new DiagnosisTarget(host, 80);
        }
        if (!portText.matches("[0-9]{1,5}")) {
            return null;
        }
        int port = Integer.parseInt(portText);
        return port >= 1 && port <= 65535 ? new DiagnosisTarget(host, port) : null;
    }

    private static boolean isIpv6(String value) {
        if (!value.contains(":") || !value.matches("[0-9a-fA-F:.]+")) {
            return false;
        }
        try {
            InetAddress.getByName(value);
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    static String maskIpAddresses(String text) {
        Matcher matcher = IPV6_PATTERN.matcher(text);
        StringBuilder masked = new StringBuilder();
        while (matcher.find()) {
            String candidate = matcher.group();
            int scope = candidate.indexOf('%');
            String address = scope < 0 ? candidate : candidate.substring(0, scope);
            String trailing = "";
            if (address.endsWith(".")) {
                address = address.substring(0, address.length() - 1);
                trailing = ".";
            }
            if (isIpv6(address)) {
                matcher.appendReplacement(masked, "••••:••••" + trailing);
            }
        }
        matcher.appendTail(masked);
        return IPV4_PATTERN.matcher(masked).replaceAll("•••.•••.•••.•••");
    }

    private boolean isHideIpEnabled() {
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", "looking_glass_hide_ip"));
        return config != null && "true".equals(config.getValue());
    }

    /**
     * 隐藏诊断结果原始文本中出现的 IP 地址（如 traceroute/mtr 逐跳的中间节点 IP），
     * 避免普通用户借助 Looking Glass 探测到面板运营方的内部网络拓扑/上游线路信息；
     * DNS 查询的结果本身就是给用户看解析出的 IP，脱敏会让该功能失去意义，因此不处理
     */
    private void maskIpAddressesInPlace(JSONObject data, String type) {
        boolean maskOutput = "traceroute".equals(type) || "mtr".equals(type) || "icmp_ping".equals(type);
        if (maskOutput) {
            String output = data.getString("output");
            if (output != null) {
                data.put("output", maskIpAddresses(output));
            }
        }
        maskField(data, "errorMessage");
        if ("ping".equals(type) && data.get("attempts") instanceof JSONArray attempts) {
            for (Object attempt : attempts) {
                if (attempt instanceof JSONObject detail) {
                    maskField(detail, "error");
                }
            }
        }
    }

    private void maskField(JSONObject data, String field) {
        String text = data.getString(field);
        if (text != null) {
            data.put(field, maskIpAddresses(text));
        }
    }

    /** 复用 NodeService.getAllNodes() 已实现的管理员/普通用户可见性判断，避免重复维护权限逻辑 */
    private Node findVisibleNode(Long nodeId) {
        if (nodeId == null) {
            return null;
        }
        Object nodeListObj = nodeService.getAllNodes().getData();
        if (!(nodeListObj instanceof List<?>)) {
            return null;
        }
        for (Object o : (List<?>) nodeListObj) {
            if (o instanceof Node && nodeId.equals(((Node) o).getId())) {
                return (Node) o;
            }
        }
        return null;
    }
}
