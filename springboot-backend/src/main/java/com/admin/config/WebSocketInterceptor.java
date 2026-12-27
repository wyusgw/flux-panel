package com.admin.config;


import com.admin.common.dto.NodeSettingsSnapshot;
import cn.hutool.core.lang.Validator;
import org.springframework.beans.factory.annotation.Value;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.Node;
import com.admin.entity.User;
import com.admin.mapper.UserMapper;
import com.admin.service.NodeService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.support.HttpSessionHandshakeInterceptor;

import javax.annotation.Resource;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Objects;


@Configuration
@Slf4j
public class WebSocketInterceptor extends HttpSessionHandshakeInterceptor {

    @Value("${NODE_TRUSTED_PROXY:}")
    private String trustedProxy = "";

    @Resource
    NodeService nodeService;

    @Resource
    UserMapper userMapper;

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler, Exception ex) {

    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler, Map<String, Object> attributes) throws Exception {
        ServletServerHttpRequest serverHttpRequest = (ServletServerHttpRequest) request;
        String secret = serverHttpRequest.getServletRequest().getParameter("secret");
        String type = serverHttpRequest.getServletRequest().getParameter("type");
        String version = serverHttpRequest.getServletRequest().getParameter("version");
        String http = serverHttpRequest.getServletRequest().getParameter("http");
        String tls = serverHttpRequest.getServletRequest().getParameter("tls");
        String socks = serverHttpRequest.getServletRequest().getParameter("socks");
        String ss = serverHttpRequest.getServletRequest().getParameter("ss");
        if (Objects.equals(type, "1")) {
            System.out.println("type: " + type + " - version: " + version + " - IP: " + getClientIp(request));
            Node node = nodeService.getOne(new QueryWrapper<Node>().eq("secret", secret));
            if (node == null) {
                log.info("节点验证失败：未找到匹配的secret");
                return false;
            }
            attributes.put("id", node.getId());
            attributes.put("nodeSecret", secret);
            String sourceIp = nodeSourceIp(request);
            if (sourceIp != null) attributes.put("sourceIp", sourceIp);
            attributes.put("nodeVersion", version);
            NodeSettingsSnapshot settings = NodeSettingsSnapshot.decode(request.getHeaders().getFirst("X-Node-Settings"), secret);
            if (settings != null) {
                attributes.put("nodeSettings", settings);
            }
            attributes.put("http",http);
            attributes.put("tls",tls);
            attributes.put("socks",socks);
            // 旧版节点不上报 ss
            if (ss != null) {
                attributes.put("ss", ss);
            }
            log.info("节点 {} 通过验证，版本: {}", node.getId(), version);
            // 不在这里更新状态，等到连接建立后再统一更新
        }else {
            boolean b = JwtUtil.validateToken(secret);
            if (!b) return false;
            // 这里不经过 HTTP 拦截器，要自己回数据库核对：取消管理员、封禁或删除后，旧令牌不能继续接收节点信息
            User user = userMapper.selectById(JwtUtil.getUserIdFromToken(secret));
            boolean demo = JwtUtil.isDemoToken(secret);
            if (!JwtUtil.matchesSession(secret, user)
                    || !WebSocketServer.canKeepUserSession(user, JwtUtil.getRoleIdFromToken(secret), demo)) {
                return false;
            }
            attributes.put("id", JwtUtil.getUserIdFromToken(secret));
            attributes.put("roleId", user.getRoleId());
            attributes.put("demo", demo);
            attributes.put("probeBatch", "1".equals(serverHttpRequest.getServletRequest().getParameter("probeBatch")));
            if (user.getSessionVersion() != null) {
                attributes.put("sessionVersion", user.getSessionVersion());
            }
        }
        attributes.put("type", type);
        return true;
    }

    // 仅信任面板指定的反向代理重写的地址，直连节点不能自行指定来源。
    String nodeSourceIp(ServerHttpRequest request) {
        InetSocketAddress peer = request.getRemoteAddress();
        if (peer == null || peer.isUnresolved()) return null;
        if (!trustedProxy.isBlank()) {
            try {
                if (Arrays.asList(InetAddress.getAllByName(trustedProxy)).contains(peer.getAddress())) {
                    String ip = request.getHeaders().getFirst("X-Real-IP");
                    return ip != null && (Validator.isIpv4(ip) || Validator.isIpv6(ip)) ? ip : null;
                }
            } catch (UnknownHostException e) {
                log.warn("无法解析节点反向代理 {}", trustedProxy);
                return null;
            }
        }
        return peer.getAddress().getHostAddress().split("%")[0];
    }

    public String getClientIp(ServerHttpRequest request) {
        InetSocketAddress remoteAddress = request.getRemoteAddress();
        if (remoteAddress != null && !remoteAddress.isUnresolved()) {
            return remoteAddress.getAddress().getHostAddress();
        }
        return null;
    }


}
