package com.admin.service.impl;

import com.admin.common.lang.R;
import com.admin.entity.Node;
import com.admin.entity.NodeDailyRawFlow;
import com.admin.entity.NodeOnlineHistory;
import com.admin.entity.Order;
import com.admin.mapper.NodeOnlineHistoryMapper;
import com.admin.mapper.OrderMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.admin.entity.User;
import com.admin.entity.UserDailyRawFlow;
import com.admin.service.DashboardService;
import com.admin.service.NodeDailyRawFlowService;
import com.admin.service.NodeService;
import com.admin.service.UserDailyRawFlowService;
import com.admin.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
public class DashboardServiceImpl implements DashboardService {

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final int RANKING_SIZE = 10;

    @Resource
    private UserDailyRawFlowService userDailyRawFlowService;

    @Resource
    private NodeDailyRawFlowService nodeDailyRawFlowService;

    @Resource
    private UserService userService;

    @Resource
    private NodeService nodeService;

    @Resource
    private NodeOnlineHistoryMapper nodeOnlineHistoryMapper;

    @Resource
    private OrderMapper orderMapper;

    public record RechargePoint(String label, BigDecimal amount) {}

    public record RechargeStats(BigDecimal today, BigDecimal yesterday, BigDecimal thisMonth, BigDecimal lastMonth,
                                List<RechargePoint> dailyTrend, List<RechargePoint> monthlyTrend) {}

    @Override
    public R getRechargeStats() {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        YearMonth month = YearMonth.from(today);
        long since = month.minusMonths(5).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli();
        List<Order> paidRecharges = orderMapper.selectList(new QueryWrapper<Order>()
                .select("amount", "paid_time", "created_time")
                .eq("type", RechargeServiceImpl.ORDER_TYPE_RECHARGE)
                .eq("order_status", RechargeServiceImpl.ORDER_STATUS_PAID)
                .apply("COALESCE(NULLIF(paid_time, 0), created_time) >= {0}", since));

        Map<LocalDate, BigDecimal> daily = new HashMap<>();
        Map<YearMonth, BigDecimal> monthly = new HashMap<>();
        for (Order recharge : paidRecharges) {
            Long paidAt = recharge.getPaidTime();
            if (paidAt == null || paidAt == 0L) {
                paidAt = recharge.getCreatedTime();
            }
            if (paidAt == null || recharge.getAmount() == null) {
                continue;
            }
            LocalDate day = Instant.ofEpochMilli(paidAt).atZone(zone).toLocalDate();
            daily.merge(day, recharge.getAmount(), BigDecimal::add);
            monthly.merge(YearMonth.from(day), recharge.getAmount(), BigDecimal::add);
        }

        List<RechargePoint> dailyTrend = new ArrayList<>(14);
        for (LocalDate day = today.minusDays(13); !day.isAfter(today); day = day.plusDays(1)) {
            dailyTrend.add(new RechargePoint(day.getMonthValue() + "/" + day.getDayOfMonth(),
                    daily.getOrDefault(day, BigDecimal.ZERO)));
        }
        List<RechargePoint> monthlyTrend = new ArrayList<>(6);
        for (YearMonth entry = month.minusMonths(5); !entry.isAfter(month); entry = entry.plusMonths(1)) {
            monthlyTrend.add(new RechargePoint(entry.getMonthValue() + "月", monthly.getOrDefault(entry, BigDecimal.ZERO)));
        }
        return R.ok(new RechargeStats(daily.getOrDefault(today, BigDecimal.ZERO),
                daily.getOrDefault(today.minusDays(1), BigDecimal.ZERO), monthly.getOrDefault(month, BigDecimal.ZERO),
                monthly.getOrDefault(month.minusMonths(1), BigDecimal.ZERO), dailyTrend, monthlyTrend));
    }

    @Override
    public R getFlowStats() {
        String today = LocalDate.now().format(DAY_FORMAT);
        String yesterday = LocalDate.now().minusDays(1).format(DAY_FORMAT);

        List<UserDailyRawFlow> todayUserFlows = userDailyRawFlowService.listByDay(today);
        List<UserDailyRawFlow> yesterdayUserFlows = userDailyRawFlowService.listByDay(yesterday);
        List<NodeDailyRawFlow> todayNodeFlows = nodeDailyRawFlowService.listByDay(today);
        List<NodeDailyRawFlow> yesterdayNodeFlows = nodeDailyRawFlowService.listByDay(yesterday);

        Map<Long, String> userNames = loadUserNames(todayUserFlows, yesterdayUserFlows);
        Map<Long, String> nodeNames = loadNodeNames(todayNodeFlows, yesterdayNodeFlows);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("todayTotal", sumRawBytes(todayUserFlows));
        result.put("yesterdayTotal", sumRawBytes(yesterdayUserFlows));
        result.put("todayUserRanking", rankUsers(todayUserFlows, userNames));
        result.put("yesterdayUserRanking", rankUsers(yesterdayUserFlows, userNames));
        result.put("todayNodeRanking", rankNodes(todayNodeFlows, nodeNames));
        result.put("yesterdayNodeRanking", rankNodes(yesterdayNodeFlows, nodeNames));
        return R.ok(result);
    }

    @Override
    public R getNodeOnlineTrend(String range) {
        boolean month = "month".equals(range);
        long now = System.currentTimeMillis();
        long since = month ? now - 30L * 24 * 60 * 60 * 1000 : now - 24L * 60 * 60 * 1000;
        List<NodeOnlineHistory> records = nodeOnlineHistoryMapper.selectList(new QueryWrapper<NodeOnlineHistory>()
                .ge("sample_time", since)
                .orderByAsc("sample_time"));

        List<Map<String, Object>> points = new ArrayList<>();
        if (!month) {
            for (NodeOnlineHistory record : records) {
                points.add(trendPoint(record.getSampleTime(), record.getOnlineCount(), offlineOf(record)));
            }
            return R.ok(points);
        }

        // 按自然日汇总：取当日采样中的最多在线数与最多离线数；按日期顺序输出，没有采样的日期不补点
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        Map<LocalDate, int[]> byDay = new java.util.TreeMap<>();
        for (NodeOnlineHistory record : records) {
            LocalDate day = java.time.Instant.ofEpochMilli(record.getSampleTime()).atZone(zone).toLocalDate();
            int[] peak = byDay.computeIfAbsent(day, k -> new int[2]);
            peak[0] = Math.max(peak[0], record.getOnlineCount() != null ? record.getOnlineCount() : 0);
            peak[1] = Math.max(peak[1], offlineOf(record));
        }
        byDay.forEach((day, peak) -> points.add(trendPoint(day.atStartOfDay(zone).toInstant().toEpochMilli(), peak[0], peak[1])));
        return R.ok(points);
    }

    private int offlineOf(NodeOnlineHistory record) {
        int total = record.getTotalCount() != null ? record.getTotalCount() : 0;
        int online = record.getOnlineCount() != null ? record.getOnlineCount() : 0;
        return Math.max(0, total - online);
    }

    private Map<String, Object> trendPoint(long time, Integer online, int offline) {
        Map<String, Object> point = new LinkedHashMap<>();
        point.put("time", time);
        point.put("online", online != null ? online : 0);
        point.put("offline", offline);
        return point;
    }

    private long sumRawBytes(List<UserDailyRawFlow> flows) {
        return flows.stream().mapToLong(f -> f.getRawBytes() != null ? f.getRawBytes() : 0L).sum();
    }

    private Map<Long, String> loadUserNames(List<UserDailyRawFlow> a, List<UserDailyRawFlow> b) {
        Set<Long> ids = new HashSet<>();
        a.forEach(f -> { if (f.getUserId() != null) ids.add(f.getUserId().longValue()); });
        b.forEach(f -> { if (f.getUserId() != null) ids.add(f.getUserId().longValue()); });
        if (ids.isEmpty()) return new HashMap<>();
        return userService.listByIds(ids).stream().collect(Collectors.toMap(User::getId, User::getUser));
    }

    private Map<Long, String> loadNodeNames(List<NodeDailyRawFlow> a, List<NodeDailyRawFlow> b) {
        Set<Long> ids = new HashSet<>();
        a.forEach(f -> { if (f.getNodeId() != null) ids.add(f.getNodeId()); });
        b.forEach(f -> { if (f.getNodeId() != null) ids.add(f.getNodeId()); });
        if (ids.isEmpty()) return new HashMap<>();
        return nodeService.listByIds(ids).stream().collect(Collectors.toMap(Node::getId, Node::getName));
    }

    private List<Map<String, Object>> rankUsers(List<UserDailyRawFlow> flows, Map<Long, String> names) {
        return flows.stream()
                .filter(f -> f.getRawBytes() != null && f.getRawBytes() > 0)
                .sorted(Comparator.comparingLong(UserDailyRawFlow::getRawBytes).reversed())
                .limit(RANKING_SIZE)
                .map(f -> {
                    Long userId = f.getUserId() != null ? f.getUserId().longValue() : null;
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", names.getOrDefault(userId, "用户" + f.getUserId()));
                    row.put("value", f.getRawBytes());
                    return row;
                }).collect(Collectors.toList());
    }

    private List<Map<String, Object>> rankNodes(List<NodeDailyRawFlow> flows, Map<Long, String> names) {
        return flows.stream()
                .filter(f -> f.getRawBytes() != null && f.getRawBytes() > 0)
                .sorted(Comparator.comparingLong(NodeDailyRawFlow::getRawBytes).reversed())
                .limit(RANKING_SIZE)
                .map(f -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", names.getOrDefault(f.getNodeId(), "节点#" + f.getNodeId()));
                    row.put("value", f.getRawBytes());
                    return row;
                }).collect(Collectors.toList());
    }
}
