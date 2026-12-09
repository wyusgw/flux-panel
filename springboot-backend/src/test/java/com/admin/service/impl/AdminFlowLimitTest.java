package com.admin.service.impl;

import com.admin.common.dto.ForwardDto;
import com.admin.common.dto.ForwardUpdateDto;
import com.admin.common.lang.R;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.TunnelResolver;
import com.admin.common.utils.WebSocketServer;
import com.admin.controller.FlowController;
import com.admin.entity.Forward;
import com.admin.entity.Node;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.service.DeviceGroupService;
import com.admin.service.NodeService;
import com.admin.service.TaskQueueService;
import com.admin.service.TunnelService;
import com.admin.service.UserService;
import com.alibaba.fastjson.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

class AdminFlowLimitTest {

    private static final long GB = 1024L * 1024L * 1024L;
    private static final int ADMIN_ID = 5;

    private ForwardServiceImpl service;
    private UserService users;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(JwtUtil.class, "SECRET_KEY", "test-secret");
        service = spy(new ForwardServiceImpl());
        users = mock(UserService.class);
        ReflectionTestUtils.setField(service, "userService", users);
        ReflectionTestUtils.setField(service, "taskQueueService", mock(com.admin.service.TaskQueueService.class));
        TunnelResolver resolver = mock(TunnelResolver.class);
        Tunnel disabled = new Tunnel();
        disabled.setStatus(0);
        disabled.setType(1);
        when(resolver.resolveTunnel(any(Forward.class))).thenReturn(disabled);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    private User admin(long flow, long in, long out) {
        User user = new User();
        user.setId((long) ADMIN_ID);
        user.setUser("admin");
        user.setRoleId(0);
        user.setStatus(1);
        user.setDemoMode(0);
        user.setFlow(flow);
        user.setInFlow(in);
        user.setOutFlow(out);
        return user;
    }

    private void loginAs(User user) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", JwtUtil.generateToken(user));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        when(users.getById(any())).thenReturn(user);
    }

    private ForwardUpdateDto updateOf(Forward forward) {
        ForwardUpdateDto dto = new ForwardUpdateDto();
        dto.setId(forward.getId());
        dto.setTunnelId(3);
        return dto;
    }

    private Forward rule(int ownerId) {
        Forward forward = new Forward();
        forward.setId(7L);
        forward.setUserId(ownerId);
        forward.setTunnelId(3);
        doReturn(forward).when(service).getById(7L);
        return forward;
    }

    @Test
    void repeatingPausedImportCreatesOneRuleWithoutOpeningANodeListener() {
        loginAs(admin(99999, 0, 0));
        long entryId = 8100L;
        Node entry = new Node();
        entry.setId(entryId);
        entry.setPortSta(15000);
        entry.setPortEnd(16000);
        Tunnel tunnel = new Tunnel();
        tunnel.setStatus(1);
        tunnel.setType(1);
        tunnel.setInNodeId(entryId);
        var resolver = mock(TunnelResolver.class);
        when(resolver.resolveTunnel(3, null, null)).thenReturn(tunnel);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        var nodes = mock(NodeService.class);
        when(nodes.getNodeById(entryId)).thenReturn(entry);
        when(nodes.getOne(any())).thenReturn(entry);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        ReflectionTestUtils.setField(service, "deviceGroupService", mock(DeviceGroupService.class));
        ReflectionTestUtils.setField(service, "tunnelService", mock(TunnelService.class));
        doReturn(List.of()).when(service).list(any());
        var saved = new AtomicReference<Forward>();
        doAnswer(call -> {
            saved.set(call.getArgument(0));
            return true;
        }).when(service).save(any(Forward.class));

        var database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        try {
            var jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE forward_import_request (actor_id INT, request_id CHAR(32), "
                    + "request_hash CHAR(64), sync_pending BOOLEAN DEFAULT FALSE, PRIMARY KEY (actor_id, request_id))");
            ReflectionTestUtils.setField(service, "jdbcTemplate", jdbc);
            ReflectionTestUtils.setField(service, "transactionTemplate", new TransactionTemplate(new DataSourceTransactionManager(database)));

            var request = new ForwardDto();
            request.setTunnelId(3);
            request.setName("paused import");
            request.setRemoteAddr("192.0.2.20:8080");
            request.setStartPaused(true);
            request.setImportRequestId("01".repeat(16));

            assertEquals(0, service.createForward(request).getCode());
            assertEquals(0, saved.get().getStatus());
            assertEquals(0, service.createForward(request).getCode());
            org.mockito.Mockito.verify(service).save(any(Forward.class));
            request.setName("different rule");
            assertNotEquals(0, service.createForward(request).getCode());
        } finally {
            database.shutdown();
        }
    }

    @Test
    void flowRules() {
        long now = System.currentTimeMillis();
        assertNull(ForwardServiceImpl.adminBlockReason(admin(99999, 0, 0), now));
        assertNull(ForwardServiceImpl.adminBlockReason(admin(User.UNLIMITED_TRAFFIC_GB, 99_999 * GB, GB), now));
        assertNull(ForwardServiceImpl.adminBlockReason(admin(10, 5 * GB, 5 * GB - 1), now));
        assertEquals("用户流量已用完", ForwardServiceImpl.adminBlockReason(admin(0, 0, 0), now));
        assertEquals("用户流量已用完", ForwardServiceImpl.adminBlockReason(admin(10, 6 * GB, 4 * GB), now));
    }

    @Test
    void expiredAdminIsBlockedButNoExpiryOrFutureExpiryIsNot() {
        long now = 1_000_000L;
        User admin = admin(99999, 0, 0);
        assertNull(ForwardServiceImpl.adminBlockReason(admin, now));
        admin.setExpTime(now + 1);
        assertNull(ForwardServiceImpl.adminBlockReason(admin, now));
        admin.setExpTime(now);
        assertEquals("当前账号已到期", ForwardServiceImpl.adminBlockReason(admin, now));
    }

    @Test
    void expiredAdminCannotCreateEditOrResumeOwnRulesButCanStillManageUsers() {
        User expired = admin(99999, 0, 0);
        expired.setExpTime(System.currentTimeMillis() - 1000);
        loginAs(expired);

        assertEquals(403, service.createForward(new ForwardDto()).getCode());
        assertEquals(403, service.updateForward(updateOf(rule(ADMIN_ID))).getCode());
        assertNotEquals(403, service.updateForward(updateOf(rule(99))).getCode());
        assertNotEquals(403, service.syncForwardForTunnel(rule(ADMIN_ID).getId(), 3, true).getCode());

        ReflectionTestUtils.setField(service, "tunnelResolver", enabledTunnelResolver());
        rule(ADMIN_ID);
        assertEquals(403, service.resumeForward(7L).getCode());
    }

    @Test
    void createFormAndSubmissionCheckTheSameOwner() {
        User actor = admin(99999, 0, 0);
        loginAs(actor);
        User target = new User();
        target.setId(99L);
        target.setRoleId(1);
        when(users.getById(99)).thenReturn(target);

        DeviceGroupService groups = mock(DeviceGroupService.class);
        ReflectionTestUtils.setField(service, "deviceGroupService", groups);
        var authorizedGroups = List.of(Map.of("id", 8, "direction", "inbound"), Map.of("id", 9, "direction", "outbound"));
        when(groups.listVisibleDeviceGroups(actor)).thenReturn(R.ok(List.of()));
        org.mockito.Mockito.doReturn(R.ok(authorizedGroups)).when(groups).listVisibleDeviceGroups(target);

        ForwardDto dto = new ForwardDto();
        dto.setUserId(99);
        assertEquals(0, service.checkCreateAccess(null).getCode());
        assertEquals("用户未购买套餐", service.checkCreateAccess(99).getMsg());
        assertEquals("用户未购买套餐", service.createForward(dto).getMsg());

        target.setPackageId(1L);
        target.setFlow(100L);
        com.admin.service.PackagePlanService plans = mock(com.admin.service.PackagePlanService.class);
        when(plans.getById(1L)).thenReturn(new com.admin.entity.PackagePlan());
        ReflectionTestUtils.setField(service, "packagePlanService", plans);
        assertEquals("用户未分配用户组", service.checkCreateAccess(99).getMsg());
        assertEquals("用户未分配用户组", service.createForward(dto).getMsg());
        target.setGroupId(7L);
        assertEquals(authorizedGroups, service.checkCreateAccess(99).getData());
        target.setUser("target");
        loginAs(target);
        assertEquals(authorizedGroups, service.checkCreateAccess(null).getData());

        target.setPackageId(null);
        when(users.getById(ADMIN_ID)).thenReturn(actor);
        dto.setUserId(ADMIN_ID);
        assertEquals("用户未购买套餐", service.checkCreateAccess(ADMIN_ID).getMsg());
        assertEquals("用户未购买套餐", service.createForward(dto).getMsg());
    }

    @Test
    void adminWithoutPackageButWithFlowCanCreate() {
        loginAs(admin(99999, 0, 0)); // packageId 为空，和默认管理员账号一样

        // 通过了流量校验，停在后面的「请指定隧道」
        assertEquals(-1, service.createForward(new ForwardDto()).getCode());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @SuppressWarnings("unchecked")
    void trafficFromInitialListenerIsRetriedUntilTheForwardTransactionFinishes(boolean created) throws Exception {
        loginAs(admin(99999, 0, 0));
        long entryId = 8100L;
        Node entry = new Node();
        entry.setId(entryId);
        entry.setPortSta(15000);
        entry.setPortEnd(16000);
        Tunnel tunnel = new Tunnel();
        tunnel.setStatus(1);
        tunnel.setType(1);
        tunnel.setInNodeId(entryId);
        var resolver = mock(TunnelResolver.class);
        when(resolver.resolveTunnel(3, null, null)).thenReturn(tunnel);
        ReflectionTestUtils.setField(service, "tunnelResolver", resolver);
        var nodes = mock(NodeService.class);
        when(nodes.getNodeById(entryId)).thenReturn(entry);
        when(nodes.getOne(any())).thenReturn(entry);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        ReflectionTestUtils.setField(service, "deviceGroupService", mock(DeviceGroupService.class));
        ReflectionTestUtils.setField(service, "tunnelService", mock(TunnelService.class));
        doReturn(List.of()).when(service).list(any());
        var controller = new FlowController();
        ReflectionTestUtils.setField(controller, "nodeService", nodes);
        ReflectionTestUtils.setField(controller, "forwardService", service);

        var database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        var sessions = (Map<Long, WebSocketSession>) ReflectionTestUtils.getField(WebSocketServer.class, "nodeSessions");
        var locks = (Map<String, Object>) ReflectionTestUtils.getField(WebSocketServer.class, "sessionLocks");
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("initial-forward-listener");
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(Map.of());
        var reportResponse = new AtomicReference<String>();
        doAnswer(call -> {
            TextMessage message = call.getArgument(0);
            JSONObject command = JSONObject.parseObject(message.getPayload());
            JSONObject reply = new JSONObject();
            reply.put("message", "OK");
            if ("AddService".equals(command.getString("type"))) {
                reportResponse.set(controller.uploadFlowData("{\"n\":\"7_5_0_tcp\",\"u\":2,\"d\":3}", "test"));
                if (!created) {
                    reply.put("message", "listener failed");
                }
            }
            ReflectionTestUtils.invokeMethod(new WebSocketServer(), "completeNodeCommand", command.getString("requestId"), reply);
            return null;
        }).when(session).sendMessage(any());
        sessions.put(entryId, session);
        try {
            var jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE pending_forward (id BIGINT PRIMARY KEY)");
            ReflectionTestUtils.setField(service, "transactionTemplate", new TransactionTemplate(new DataSourceTransactionManager(database)));
            doAnswer(call -> {
                Forward forward = call.getArgument(0);
                forward.setId(7L);
                return jdbc.update("INSERT INTO pending_forward(id) VALUES (?)", forward.getId()) == 1;
            }).when(service).save(any(Forward.class));
            var requested = new ForwardDto();
            requested.setTunnelId(3);
            requested.setName("initial rule");
            requested.setRemoteAddr("192.0.2.20:8080");
            requested.setInPort(15000);

            assertEquals(created, service.createForward(requested).getCode() == 0);
            assertEquals("retry", reportResponse.get());
            assertFalse(service.hasPendingDeploymentEntry(7L, entryId));
            assertEquals(created ? 1 : 0, jdbc.queryForObject("SELECT COUNT(*) FROM pending_forward", Integer.class));
        } finally {
            sessions.remove(entryId, session);
            locks.remove(session.getId());
            database.shutdown();
        }
    }

    @Test
    void adminOutOfFlowCannotCreate() {
        loginAs(admin(0, 0, 0));
        assertEquals(403, service.createForward(new ForwardDto()).getCode());

        loginAs(admin(10, 6 * GB, 5 * GB));
        assertEquals(403, service.createForward(new ForwardDto()).getCode());
    }

    @Test
    void adminOutOfFlowCannotEditOwnRule() {
        loginAs(admin(0, 0, 0));

        R result = service.updateForward(updateOf(rule(ADMIN_ID)));

        assertEquals(403, result.getCode());
        assertEquals("用户流量已用完", result.getMsg());
    }

    @Test
    void adminOutOfFlowCanStillEditAUsersRule() {
        loginAs(admin(0, 0, 0));

        // 没被流量拦下，走到后面的隧道检查
        assertNotEquals(403, service.updateForward(updateOf(rule(99))).getCode());
    }

    @Test
    void tunnelSyncIsNotBlockedByTheAdminsFlow() {
        loginAs(admin(0, 0, 0));

        assertNotEquals(403, service.syncForwardForTunnel(rule(ADMIN_ID).getId(), 3, true).getCode());
    }

    @Test
    void resumeIsGuardedTheSameWay() {
        ReflectionTestUtils.setField(service, "tunnelResolver", enabledTunnelResolver());
        loginAs(admin(0, 0, 0));
        rule(ADMIN_ID);
        assertEquals(403, service.resumeForward(7L).getCode());

        // 管理员恢复别人的规则不受自己的流量限制；节点不存在时规则记为运行中并登记同步任务，不再报错
        User owner = admin(99999, 0, 0);
        owner.setId(99L);
        when(users.getById(99)).thenReturn(owner);
        doReturn(true).when(service).update(org.mockito.ArgumentMatchers.isNull(), any());
        TaskQueueService queue = mock(TaskQueueService.class);
        when(queue.enqueue(anyString(), anyString(), anyString(), any(), anyString())).thenReturn(1L);
        ReflectionTestUtils.setField(service, "taskQueueService", queue);
        EmbeddedDatabase database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        try {
            ReflectionTestUtils.setField(service, "transactionTemplate",
                    new TransactionTemplate(new DataSourceTransactionManager(database)));
            rule(99);
            assertEquals(0, service.resumeForward(7L).getCode());
        } finally {
            database.shutdown();
        }
    }

    private TunnelResolver enabledTunnelResolver() {
        TunnelResolver resolver = mock(TunnelResolver.class);
        Tunnel tunnel = new Tunnel();
        tunnel.setStatus(1);
        tunnel.setType(1);
        tunnel.setInNodeId(1L);
        when(resolver.resolveTunnel(any(Forward.class))).thenReturn(tunnel);
        com.admin.service.NodeService nodes = mock(com.admin.service.NodeService.class);
        ReflectionTestUtils.setField(service, "nodeService", nodes);
        return resolver;
    }
}
