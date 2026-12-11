package com.admin.service;

import com.admin.common.dto.FlowDto;
import com.admin.common.task.ResetFlowAsync;
import com.admin.common.lang.R;
import com.admin.common.utils.TunnelResolver;
import com.admin.controller.FlowController;
import com.admin.entity.Forward;
import com.admin.entity.StatisticsFlow;
import com.admin.entity.Tunnel;
import com.admin.entity.User;
import com.admin.mapper.NodeDailyRawFlowMapper;
import com.admin.mapper.ForwardMapper;
import com.admin.mapper.UserDailyRawFlowMapper;
import com.admin.mapper.UserMapper;
import com.admin.mapper.StatisticsFlowMapper;
import com.admin.service.impl.UserServiceImpl;
import com.admin.service.impl.ForwardServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FlowAccountingStorageTest {

    private EmbeddedDatabase database;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                .setName(UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER").build();
        jdbc = new JdbcTemplate(database);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(database));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void legacySnapshotsAndBilledSamplesShareTheActualUsageHour() {
        ZonedDateTime hour = ZonedDateTime.now().truncatedTo(ChronoUnit.HOURS).minusHours(2);
        long bucket = hour.toInstant().toEpochMilli();
        StatisticsFlow legacy = new StatisticsFlow();
        legacy.setCreatedTime(hour.plusHours(1).toInstant().toEpochMilli() + 100L);
        legacy.setFlow(300L);
        legacy.setTotalFlow(2100L);
        StatisticsFlow billed = new StatisticsFlow();
        billed.setCreatedTime(bucket);
        billed.setFlow(20L);
        billed.setTotalFlow(2120L);
        StatisticsFlow nextHour = new StatisticsFlow();
        nextHour.setCreatedTime(hour.plusHours(1).toInstant().toEpochMilli());
        nextHour.setFlow(10L);

        StatisticsFlowService snapshots = mock(StatisticsFlowService.class);
        when(snapshots.list(any())).thenReturn(List.of(legacy));
        StatisticsFlowMapper mapper = mock(StatisticsFlowMapper.class);
        when(mapper.listHourlyFlow(eq(5L), anyLong(), anyLong())).thenReturn(List.of(billed, nextHour));
        UserServiceImpl users = new UserServiceImpl();
        ReflectionTestUtils.setField(users, "statisticsFlowService", snapshots);
        ReflectionTestUtils.setField(users, "statisticsFlowMapper", mapper);

        List<StatisticsFlow> result = ReflectionTestUtils.invokeMethod(users, "getLast24HoursFlowStatistics", 5L);

        assertEquals(24, result.size());
        StatisticsFlow combined = result.stream().filter(row -> row.getCreatedTime() == bucket).findFirst().orElseThrow();
        assertEquals(320L, combined.getFlow());
        assertEquals(2120L, combined.getTotalFlow());
        assertEquals(hour.format(DateTimeFormatter.ofPattern("HH:mm")), combined.getTime());
        assertEquals(10L, result.stream().filter(row -> row.getCreatedTime().equals(nextHour.getCreatedTime()))
                .findFirst().orElseThrow().getFlow());
    }

    @Test
    void spoolAliasesRemainScopedToTheOriginalNodeAcrossTokenChanges() {
        jdbc.execute("CREATE TABLE node_traffic_spool_alias (node_id bigint, spool_id char(64), PRIMARY KEY (node_id, spool_id))");
        TrafficSpoolAliases aliases = new TrafficSpoolAliases(jdbc);
        aliases.remember(8L, "fixture.invalid", "previous");
        String oldSpool = aliases.list(8L).get(0);
        aliases.remember(8L, "fixture.invalid", "rotated");
        aliases.remember(8L, "fixture.invalid", "rotated");
        aliases.remember(9L, "fixture.invalid", "unrelated");

        assertEquals(2, aliases.list(8L).size());
        assertTrue(aliases.list(8L).contains(oldSpool));
        assertFalse(aliases.list(9L).contains(oldSpool));
    }

    @Test
    void oldTokensCanBeRecognizedInLaterInstallCommandsWithoutRetainingTheirValues() {
        jdbc.execute("CREATE TABLE node_traffic_spool_token (node_id bigint, token_fingerprint char(64), "
                + "PRIMARY KEY (node_id, token_fingerprint))");
        TrafficSpoolAliases aliases = new TrafficSpoolAliases(jdbc);
        aliases.rememberPreviousToken(8L, "initial-secret");
        aliases.rememberPreviousToken(8L, "next-secret");
        aliases.rememberPreviousToken(9L, "other-node");
        assertEquals(java.util.Set.of(TrafficSpoolAliases.fingerprint("initial-secret"),
                TrafficSpoolAliases.fingerprint("next-secret")), java.util.Set.copyOf(aliases.previousTokens(8L)));
        assertFalse(aliases.previousTokens(8L).contains(TrafficSpoolAliases.fingerprint("other-node")));
    }

    @Test
    void delayedSamplesUseTheRateEffectiveAtTheirTimestamp() {
        jdbc.execute("CREATE TABLE flow_billing_history (source_type varchar(12), source_id bigint, effective_at bigint, "
                + "single_direction boolean, multiplier decimal(16,6), PRIMARY KEY (source_type, source_id, effective_at))");
        FlowBillingHistory tariffs = new FlowBillingHistory(jdbc);
        var tunnel = FlowBillingHistory.Source.TUNNEL;
        var device = FlowBillingHistory.Source.DEVICE_GROUP;
        var old = new FlowBillingHistory.Rate(false, BigDecimal.ONE);
        var next = new FlowBillingHistory.Rate(true, BigDecimal.valueOf(2));

        transactions.executeWithoutResult(status -> tariffs.recordChange(tunnel, 4L, old, next, 100L));
        transactions.executeWithoutResult(status -> {
            tariffs.recordChange(tunnel, 4L, next, old, 200L);
            status.setRollbackOnly();
        });

        assertFalse(tariffs.at(tunnel, 4L, 99L, next).singleDirection());
        assertEquals(0, tariffs.at(tunnel, 4L, 99L, next).multiplier().compareTo(BigDecimal.ONE));
        assertTrue(tariffs.at(tunnel, 4L, 100L, next).singleDirection());
        assertEquals(0, tariffs.at(tunnel, 4L, 250L, next).multiplier().compareTo(BigDecimal.valueOf(2)));
        assertEquals(old, tariffs.at(device, 4L, 250L, old));
    }

    @Test
    void delayedReportKeepsItsPreviousRouteAndEntryWhenTheRuleAndDeviceMove() {
        jdbc.execute("CREATE TABLE forward_flow_route (forward_id bigint, effective_at bigint, tunnel_id int, "
                + "in_device_group_id bigint, entry_node_id bigint, single_direction boolean, multiplier decimal(16,6), "
                + "PRIMARY KEY (forward_id, effective_at))");
        jdbc.execute("CREATE TABLE device_group_flow_entry (device_group_id bigint, effective_at bigint, entry_node_id bigint, "
                + "PRIMARY KEY (device_group_id, effective_at))");
        FlowBillingHistory history = new FlowBillingHistory(jdbc);
        var old = new FlowBillingHistory.Route(3, null, 1L, new FlowBillingHistory.Rate(true, BigDecimal.ONE));
        var next = new FlowBillingHistory.Route(null, 6L, 2L, new FlowBillingHistory.Rate(false, BigDecimal.valueOf(2)));

        transactions.executeWithoutResult(status -> history.recordRouteChange(10L, old, next, 100L));
        transactions.executeWithoutResult(status -> history.recordDeviceEntryChange(6L, 2L, 4L, 200L));

        assertTrue(history.routeAt(10L, 99L, next).sameAttachment(old));
        assertTrue(history.routeAt(10L, 99L, next).rate().singleDirection());
        assertTrue(history.routeAt(10L, 199L, next).sameAttachment(next));
        assertEquals(4L, history.routeAt(10L, 200L, next).entryNodeId());
    }

    @Test
    void accountExpiryPausesRulesWithoutBanningTheirOwner() throws Exception {
        jdbc.execute("CREATE TABLE `user` (id bigint PRIMARY KEY, role_id int, status int, exp_time bigint, disable_reason int)");
        jdbc.execute("CREATE TABLE `forward` (id bigint PRIMARY KEY, user_id bigint, status int)");
        jdbc.update("INSERT INTO `user` VALUES (1, 1, 1, 1, 0), (2, 1, 1, ?, 0)", Long.MAX_VALUE);
        jdbc.update("INSERT INTO `forward` VALUES (10, 1, 1), (11, 1, 0), (12, 2, 1)");

        SqlSessionTemplate session = mappers(UserMapper.class, ForwardMapper.class);
        UserServiceImpl users = new UserServiceImpl();
        ReflectionTestUtils.setField(users, "baseMapper", session.getMapper(UserMapper.class));
        ForwardServiceImpl forwards = spy(new ForwardServiceImpl());
        ReflectionTestUtils.setField(forwards, "baseMapper", session.getMapper(ForwardMapper.class));
        ReflectionTestUtils.setField(forwards, "userService", users);
        ReflectionTestUtils.setField(forwards, "transactionTemplate", transactions);
        doAnswer(call -> {
            Long id = call.getArgument(0);
            jdbc.update("UPDATE `forward` SET status = 0 WHERE id = ?", id);
            return R.ok();
        }).when(forwards).pauseForwardForPolicy(anyLong(), eq(null));

        ResetFlowAsync task = new ResetFlowAsync();
        ReflectionTestUtils.setField(task, "userService", users);
        ReflectionTestUtils.setField(task, "forwardService", forwards);
        task.user();
        task.user();

        assertEquals(1, jdbc.queryForObject("SELECT status FROM `user` WHERE id = 1", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT disable_reason FROM `user` WHERE id = 1", Integer.class));
        assertEquals(List.of(0, 0, 1), jdbc.queryForList("SELECT status FROM `forward` ORDER BY id", Integer.class));
        verify(forwards).pauseForwardForPolicy(10L, null);
        verify(forwards, never()).pauseForwardForPolicy(11L, null);
    }

    @Test
    void theScheduledResetDoesNotEraseTrafficAlreadyAcceptedInTheNewCycle() throws Exception {
        jdbc.execute("CREATE TABLE `user` (id bigint PRIMARY KEY, in_flow bigint, out_flow bigint, "
                + "flow_reset_time bigint, flow_reset_clock varchar(5), last_flow_reset_at bigint)");
        jdbc.update("INSERT INTO `user` VALUES (1, 40, 70, 1, '00:00', 0)");

        UserServiceImpl users = new UserServiceImpl();
        ReflectionTestUtils.setField(users, "baseMapper", mappers(UserMapper.class).getMapper(UserMapper.class));
        ResetFlowAsync resets = new ResetFlowAsync();
        ReflectionTestUtils.setField(resets, "userService", users);
        User stale = new User();
        stale.setId(1L);
        stale.setFlowResetTime(1L);
        stale.setFlowResetClock("00:00");
        stale.setLastFlowResetAt(0L);
        ZonedDateTime sampledAt = ZonedDateTime.parse("2026-04-01T00:00:01+08:00[Asia/Taipei]");
        FlowDto billed = new FlowDto();
        billed.setD(12L);
        billed.setU(5L);

        transactions.executeWithoutResult(status -> {
            assertTrue(resets.advanceUserCycle(stale, sampledAt));
            UpdateWrapper<User> increment = ReflectionTestUtils.invokeMethod(FlowController.class, "cycleFlowIncrement",
                    stale.getId(), billed, sampledAt.toInstant().toEpochMilli());
            assertTrue(users.update(null, increment));
        });
        assertFalse(resets.advanceUserCycle(stale, sampledAt.plusSeconds(4)));
        assertEquals(12L, jdbc.queryForObject("SELECT in_flow FROM `user` WHERE id = 1", Long.class));
        assertEquals(5L, jdbc.queryForObject("SELECT out_flow FROM `user` WHERE id = 1", Long.class));
    }

    @Test
    void rawFlowUpsertsAccumulateAndJoinTheReportTransaction() throws Exception {
        jdbc.execute("CREATE TABLE user_daily_raw_flow (id bigint AUTO_INCREMENT PRIMARY KEY, user_id int, "
                + "`day` varchar(10), raw_bytes bigint, updated_time bigint, UNIQUE (user_id, `day`))");
        jdbc.execute("CREATE TABLE node_daily_raw_flow (id bigint AUTO_INCREMENT PRIMARY KEY, node_id bigint, "
                + "`day` varchar(10), raw_bytes bigint, updated_time bigint, UNIQUE (node_id, `day`))");
        SqlSessionTemplate session = mappers(UserDailyRawFlowMapper.class, NodeDailyRawFlowMapper.class);
        UserDailyRawFlowMapper users = session.getMapper(UserDailyRawFlowMapper.class);
        NodeDailyRawFlowMapper nodes = session.getMapper(NodeDailyRawFlowMapper.class);
        String day = "2026-11-30";

        transactions.executeWithoutResult(status -> {
            users.addRaw(1, day, 5, 100);
            nodes.addRaw(2L, day, 5, 100);
        });
        transactions.executeWithoutResult(status -> {
            users.addRaw(1, day, 7, 101);
            nodes.addRaw(2L, day, 7, 101);
            status.setRollbackOnly();
        });
        transactions.executeWithoutResult(status -> {
            users.addRaw(1, day, 13, 102);
            nodes.addRaw(2L, day, 13, 102);
        });

        assertEquals(18L, jdbc.queryForObject("SELECT raw_bytes FROM user_daily_raw_flow", Long.class));
        assertEquals(18L, jdbc.queryForObject("SELECT raw_bytes FROM node_daily_raw_flow", Long.class));
    }
    @Test
    void aReportCrossingResetAndRateChangeBillsTheCorrectPortionsOnce() throws Exception {
        createReportTables();
        ZonedDateTime hour = ZonedDateTime.now().truncatedTo(ChronoUnit.HOURS).minusHours(1);
        long start = hour.toInstant().toEpochMilli() + 1_000;
        long reset = start + 5_000;
        jdbc.update("INSERT INTO `user` VALUES (5, 0, 0, -1, '00:00', ?)", reset);
        FlowBillingHistory history = new FlowBillingHistory(jdbc);
        history.recordChange(FlowBillingHistory.Source.TUNNEL, 4L,
                new FlowBillingHistory.Rate(false, BigDecimal.ONE),
                new FlowBillingHistory.Rate(false, BigDecimal.valueOf(2)), reset);

        ForwardService forwards = mock(ForwardService.class);
        Forward forward = rule();
        forward.setLastFlowResetAt(reset);
        when(forwards.getById("10")).thenReturn(forward);
        when(forwards.getOne(any())).thenReturn(forward);
        when(forwards.update(any(), any())).thenReturn(true);
        TunnelResolver resolver = mock(TunnelResolver.class);
        Tunnel current = new Tunnel();
        current.setInNodeId(8L);
        current.setTrafficRatio(BigDecimal.valueOf(2));
        when(resolver.resolveTunnel(forward)).thenReturn(current);
        StatisticsFlowMapper hourly = mock(StatisticsFlowMapper.class);
        NodeDailyRawFlowService nodes = mock(NodeDailyRawFlowService.class);
        FlowController controller = reportController(history, forwards, resolver, hourly, nodes);
        FlowDto report = report(start, start + 10_000);
        // The first burst is before reset. The smaller second burst falls exactly on the new rate and cycle.
        report.setTrafficSamples(Base64.getEncoder().encodeToString(new byte[]{0, 9, 18, (byte) 0x88, 0x27, 1, 2}));

        assertEquals("ok", upload(controller, report));
        assertEquals("ok", upload(controller, report));
        report.setStreamId(null);
        report.setSequence(null);
        assertEquals("invalid_report_id", upload(controller, report));
        assertEquals("invalid_report_id", upload(controller, report));
        assertEquals(2L, jdbc.queryForObject("SELECT out_flow FROM `user` WHERE id = 5", Long.class));
        assertEquals(4L, jdbc.queryForObject("SELECT in_flow FROM `user` WHERE id = 5", Long.class));
        String label = hour.format(DateTimeFormatter.ofPattern("HH:mm"));
        verify(hourly).addHourlyFlow(5, hour.toInstant().toEpochMilli(), label, 27L);
        verify(hourly).addHourlyFlow(5, hour.toInstant().toEpochMilli(), label, 6L);
        verify(forwards).update(any(), any());
        verify(nodes).recordRaw(8L, hour.toLocalDate().toString(), 27L);
        verify(nodes).recordRaw(8L, hour.toLocalDate().toString(), 3L);
    }

    @Test
    void anAcknowledgedReportForADeletedRuleStillCreditsTheAccount() throws Exception {
        createReportTables();
        ZonedDateTime hour = ZonedDateTime.now().truncatedTo(ChronoUnit.HOURS).minusHours(1);
        long start = hour.toInstant().toEpochMilli() + 1_000;
        jdbc.update("INSERT INTO `user` VALUES (5, 0, 0, -1, '00:00', 0)");
        FlowBillingHistory history = new FlowBillingHistory(jdbc);
        history.archiveForward(rule(), new FlowBillingHistory.Route(4, null, 8L,
                new FlowBillingHistory.Rate(false, BigDecimal.ONE)), start + 5_000);
        ForwardService forwards = mock(ForwardService.class);
        StatisticsFlowMapper hourly = mock(StatisticsFlowMapper.class);
        NodeDailyRawFlowService nodes = mock(NodeDailyRawFlowService.class);
        FlowController controller = reportController(history, forwards, mock(TunnelResolver.class), hourly, nodes);
        FlowDto report = report(start, start + 4_000);

        assertEquals("ok", ReflectionTestUtils.invokeMethod(controller, "processFlowData", report, 9L));
        assertEquals(0L, jdbc.queryForObject("SELECT out_flow FROM `user` WHERE id = 5", Long.class));
        assertEquals("ok", upload(controller, report));
        assertEquals("ok", upload(controller, report));
        assertEquals(10L, jdbc.queryForObject("SELECT out_flow FROM `user` WHERE id = 5", Long.class));
        assertEquals(20L, jdbc.queryForObject("SELECT in_flow FROM `user` WHERE id = 5", Long.class));
        verify(hourly).addHourlyFlow(5, hour.toInstant().toEpochMilli(),
                hour.format(DateTimeFormatter.ofPattern("HH:mm")), 30L);
        verify(nodes).recordRaw(8L, hour.toLocalDate().toString(), 30L);
        verify(forwards, never()).update(any(), any());
    }

    @Test
    void aRestoredReportKeepsItsIdentityAcrossNodeChanges() throws Exception {
        createReportTables();
        jdbc.update("INSERT INTO user VALUES (5, 0, 0, -1, '00:00', 0)");
        long end = System.currentTimeMillis() - 10_000;
        FlowDto report = report(end - 1_000, end);

        ForwardService forwards = mock(ForwardService.class);
        Forward forward = rule();
        when(forwards.getById("10")).thenReturn(forward);
        when(forwards.getOne(any())).thenReturn(forward);
        when(forwards.update(any(), any())).thenReturn(true);
        TunnelResolver resolver = mock(TunnelResolver.class);
        Tunnel tunnel = new Tunnel();
        tunnel.setInNodeId(8L);
        tunnel.setTrafficRatio(BigDecimal.ONE);
        when(resolver.resolveTunnel(forward)).thenReturn(tunnel);
        FlowBillingHistory history = new FlowBillingHistory(jdbc);
        FlowController controller = reportController(history, forwards, resolver, mock(StatisticsFlowMapper.class),
                mock(NodeDailyRawFlowService.class));

        assertEquals("ok", upload(controller, report));
        var rate = new FlowBillingHistory.Rate(false, BigDecimal.ONE);
        history.recordRouteChange(10L, new FlowBillingHistory.Route(4, null, 8L, rate),
                new FlowBillingHistory.Route(4, null, 9L, rate), end + 1_000);
        tunnel.setInNodeId(9L);

        assertEquals("ok", ReflectionTestUtils.invokeMethod(controller, "processFlowData", report, 9L));
        assertEquals(30L, jdbc.queryForObject("SELECT in_flow + out_flow FROM user WHERE id = 5", Long.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM flow_stream_cursor", Integer.class));

        report.setSequence(2L);
        assertEquals("ok", ReflectionTestUtils.invokeMethod(controller, "processFlowData", report, 9L));
        assertEquals(60L, jdbc.queryForObject("SELECT in_flow + out_flow FROM user WHERE id = 5", Long.class));
    }

    @Test
    void streamCursorMigrationPreservesTheHighestSequenceOnEveryRun() throws Exception {
        createReportTables();
        jdbc.execute("CREATE TABLE flow_report_cursor (node_id bigint, stream_id varchar(20), last_sequence bigint, "
                + "PRIMARY KEY (node_id, stream_id))");
        jdbc.execute("INSERT INTO flow_report_cursor VALUES (8, 'fixture', 5), (9, 'fixture', 9)");
        String update = Files.readString(Path.of("..", "database", "update.sql"));
        int offset = update.indexOf("INSERT INTO `flow_stream_cursor`");
        String migration = update.substring(offset, update.indexOf(';', offset));
        jdbc.execute(migration);
        assertEquals(9L, jdbc.queryForObject("SELECT last_sequence FROM flow_stream_cursor", Long.class));
        jdbc.update("UPDATE flow_stream_cursor SET last_sequence = 12");
        jdbc.execute(migration);
        assertEquals(12L, jdbc.queryForObject("SELECT last_sequence FROM flow_stream_cursor", Long.class));
    }

    private void createReportTables() {
        jdbc.execute("CREATE TABLE `user` (id bigint PRIMARY KEY, in_flow bigint, out_flow bigint, "
                + "flow_reset_time bigint, flow_reset_clock varchar(5), last_flow_reset_at bigint)");
        jdbc.execute("CREATE TABLE flow_billing_history (source_type varchar(12), source_id bigint, effective_at bigint, "
                + "single_direction boolean, multiplier decimal(16,6), PRIMARY KEY (source_type, source_id, effective_at))");
        jdbc.execute("CREATE TABLE forward_flow_route (forward_id bigint, effective_at bigint, tunnel_id int, "
                + "in_device_group_id bigint, entry_node_id bigint, single_direction boolean, multiplier decimal(16,6), "
                + "PRIMARY KEY (forward_id, effective_at))");
        jdbc.execute("CREATE TABLE flow_stream_cursor (stream_id varchar(20) PRIMARY KEY, last_sequence bigint)");
        jdbc.execute("CREATE TABLE deleted_forward_flow (forward_id bigint PRIMARY KEY, user_id int, tunnel_id int, "
                + "in_device_group_id bigint, entry_node_id bigint, single_direction boolean, multiplier decimal(16,6), deleted_at bigint)");
    }

    private FlowController reportController(FlowBillingHistory history, ForwardService forwards, TunnelResolver resolver,
                                            StatisticsFlowMapper hourly, NodeDailyRawFlowService nodes) throws Exception {
        UserServiceImpl users = new UserServiceImpl() {
            @Override
            public User getById(java.io.Serializable id) {
                return null;
            }
        };
        ReflectionTestUtils.setField(users, "baseMapper", mappers(UserMapper.class).getMapper(UserMapper.class));
        FlowController controller = new FlowController();
        ReflectionTestUtils.setField(controller, "jdbc", jdbc);
        ReflectionTestUtils.setField(controller, "transactionTemplate", transactions);
        ReflectionTestUtils.setField(controller, "flowBillingHistory", history);
        ReflectionTestUtils.setField(controller, "forwardService", forwards);
        ReflectionTestUtils.setField(controller, "tunnelResolver", resolver);
        ReflectionTestUtils.setField(controller, "userService", users);
        ReflectionTestUtils.setField(controller, "userTunnelService", mock(UserTunnelService.class));
        ReflectionTestUtils.setField(controller, "resetFlow", new ResetFlowAsync());
        ReflectionTestUtils.setField(controller, "statisticsFlowMapper", hourly);
        ReflectionTestUtils.setField(controller, "userDailyRawFlowService", mock(UserDailyRawFlowService.class));
        ReflectionTestUtils.setField(controller, "nodeDailyRawFlowService", nodes);
        return controller;
    }

    private static Forward rule() {
        Forward forward = new Forward();
        forward.setId(10L);
        forward.setUserId(5);
        forward.setTunnelId(4);
        return forward;
    }

    private static FlowDto report(long start, long end) {
        FlowDto report = new FlowDto();
        report.setN("10_5_0_tcp");
        report.setU(10L);
        report.setD(20L);
        report.setStreamId("0123456789abcdefghij");
        report.setSequence(1L);
        report.setSampleStartMs(start);
        report.setSampledAtMs(end);
        return report;
    }

    private static String upload(FlowController controller, FlowDto report) {
        return ReflectionTestUtils.invokeMethod(controller, "processFlowData", report, 8L);
    }

    private SqlSessionTemplate mappers(Class<?>... types) throws Exception {
        MybatisConfiguration config = new MybatisConfiguration();
        for (Class<?> type : types) {
            config.addMapper(type);
        }
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(database);
        factory.setConfiguration(config);
        return new SqlSessionTemplate(factory.getObject());
    }

}
