package com.admin.service.impl;

import com.admin.entity.NodeTrafficCycle;
import com.admin.entity.ViteConfig;
import com.admin.mapper.NodeTrafficCycleMapper;
import com.admin.service.NodeTrafficCycleService;
import com.admin.service.ViteConfigService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 节点周期流量：节点每次上报都只在内存里累加（不碰数据库），每分钟批量落库一次；
 * 进程异常退出最多丢失最近一分钟的增量，该数据只用于节点状态页展示，不参与计费。
 */
@Slf4j
@Service
public class NodeTrafficCycleServiceImpl extends ServiceImpl<NodeTrafficCycleMapper, NodeTrafficCycle> implements NodeTrafficCycleService {

    private static final String CONFIG_RESET_DAY = "node_traffic_reset_day";
    private static final int DEFAULT_RESET_DAY = 1;
    private static final String CONFIG_RESET_TIME = "node_traffic_reset_time";
    private static final LocalTime DEFAULT_RESET_TIME = LocalTime.MIDNIGHT;

    @Resource
    @Lazy
    private ViteConfigService viteConfigService;

    private final Map<Long, NodeTrafficCycle> states = new ConcurrentHashMap<>();
    private final Set<Long> dirty = ConcurrentHashMap.newKeySet();

    /** 两次上报的开机时间相差不超过这么多秒，按同一次开机处理 */
    static final long BOOT_TIME_TOLERANCE_SECONDS = 30;

    @Override
    public NodeTrafficCycle record(Long nodeId, long rawUp, long rawDown) {
        return record(nodeId, rawUp, rawDown, null);
    }

    @Override
    public NodeTrafficCycle record(Long nodeId, long rawUp, long rawDown, Long bootTime) {
        long now = System.currentTimeMillis();
        long cycleStart = currentCycleStart(now, getResetDay(), getResetTime());

        NodeTrafficCycle state = states.computeIfAbsent(nodeId, this::loadOrCreate);
        synchronized (state) {
            if (state.getLastRawUp() == null) {
                // 这个节点第一次被记录：以本次上报为起点，从 0 开始累计
                state.setLastRawUp(rawUp);
                state.setLastRawDown(rawDown);
            }
            Long previousStart = state.getCycleStart();
            Long previousReport = state.getUpdatedTime() == null ? previousStart : state.getUpdatedTime();
            boolean newCycle = !Objects.equals(previousStart, cycleStart);
            if (newCycle) {
                // 进入新周期（或重置日被改动后起点落在新的位置）：清零重新累计
                state.setCycleStart(cycleStart);
                state.setUpBytes(0L);
                state.setDownBytes(0L);
            }
            Boolean rebooted = rebooted(state.getLastBootTime(), bootTime);
            boolean spansBoundary = newCycle && (previousReport == null || previousReport < cycleStart);
            // A reboot inside the cycle provides a known counter origin even if the previous report was before it.
            boolean rebootInCycle = Boolean.TRUE.equals(rebooted) && bootTime >= cycleStart / 1000 && bootTime <= now / 1000;
            if (!spansBoundary || rebootInCycle) {
                state.setUpBytes(state.getUpBytes() + delta(state.getLastRawUp(), rawUp, rebooted));
                state.setDownBytes(state.getDownBytes() + delta(state.getLastRawDown(), rawDown, rebooted));
            }
            state.setLastRawUp(rawUp);
            state.setLastRawDown(rawDown);
            if (bootTime != null && bootTime > 0) {
                state.setLastBootTime(bootTime);
            }
            state.setUpdatedTime(now);
            dirty.add(nodeId);

            NodeTrafficCycle snapshot = new NodeTrafficCycle();
            snapshot.setNodeId(nodeId);
            snapshot.setCycleStart(state.getCycleStart());
            snapshot.setUpBytes(state.getUpBytes());
            snapshot.setDownBytes(state.getDownBytes());
            return snapshot;
        }
    }

    /**
     * 是否重启过：两次都有开机时间时按开机时间判断；节点没上报开机时间（旧版）返回 null，按读数判断；
     * 第一次带开机时间（刚升级的节点）时不知道之前的开机时间，返回 false
     */
    static Boolean rebooted(Long lastBootTime, Long bootTime) {
        if (bootTime == null || bootTime <= 0) {
            return null;
        }
        if (lastBootTime == null) {
            return false;
        }
        return Math.abs(bootTime - lastBootTime) > BOOT_TIME_TOLERANCE_SECONDS;
    }

    /**
     * 本次上报相对上次的增量：
     * 重启过（开机时间变了）时网卡计数从 0 开始，本次读数整体就是增量；
     * 没重启但读数变小，是统计范围变了（容器的虚拟网卡消失、节点程序升级后只统计物理网卡），从本次读数重新计数，不算增量；
     * 不知道是否重启（旧版节点）时沿用原来的做法：读数变小就当作重启
     */
    static long delta(long last, long raw, Boolean rebooted) {
        if (Boolean.TRUE.equals(rebooted)) {
            return raw;
        }
        if (raw >= last) {
            return raw - last;
        }
        return rebooted == null ? raw : 0L;
    }

    @Override
    public long usedBytes(Long nodeId) {
        NodeTrafficCycle state = states.computeIfAbsent(nodeId, this::loadOrCreate);
        return usedBytes(state, currentCycleStart(System.currentTimeMillis(), getResetDay(), getResetTime()));
    }

    @Override
    public Map<Long, Long> usedBytesByNode(Set<Long> nodeIds) {
        if (nodeIds.isEmpty()) return Map.of();
        long cycleStart = currentCycleStart(System.currentTimeMillis(), getResetDay(), getResetTime());
        // 启动后尚未上报的节点一次查完，已上报或已手动清零的节点以内存为准。
        var missing = nodeIds.stream().filter(id -> !states.containsKey(id)).toList();
        Map<Long, Long> result = new HashMap<>();
        if (!missing.isEmpty()) {
            for (NodeTrafficCycle row : list(new QueryWrapper<NodeTrafficCycle>().in("node_id", missing))) {
                result.put(row.getNodeId(), usedBytes(row, cycleStart));
            }
        }
        for (Long id : nodeIds) {
            NodeTrafficCycle state = states.get(id);
            if (state != null) result.put(id, usedBytes(state, cycleStart));
            else result.putIfAbsent(id, 0L);
        }
        return result;
    }

    private static long usedBytes(NodeTrafficCycle state, long cycleStart) {
        synchronized (state) {
            if (!Objects.equals(state.getCycleStart(), cycleStart)) {
                return 0L;
            }
            return state.getUpBytes() + state.getDownBytes();
        }
    }

    @Override
    public boolean clear(Long nodeId) {
        NodeTrafficCycle state = states.computeIfAbsent(nodeId, this::loadOrCreate);
        synchronized (state) {
            // 从没上报过就没有可清的，也不能落库：周期起点不允许为空
            if (state.getCycleStart() == null) {
                return true;
            }
            // 保留网卡计数基准，落库成功后再更新内存。
            NodeTrafficCycle cleared = snapshot(state);
            cleared.setUpBytes(0L);
            cleared.setDownBytes(0L);
            try {
                if (!this.saveOrUpdate(cleared)) {
                    return false;
                }
            } catch (RuntimeException e) {
                log.warn("重置节点周期流量落库失败: nodeId={}", nodeId, e);
                return false;
            }
            state.setId(cleared.getId());
            state.setUpBytes(cleared.getUpBytes());
            state.setDownBytes(cleared.getDownBytes());
            dirty.remove(nodeId);
            return true;
        }
    }

    private NodeTrafficCycle loadOrCreate(Long nodeId) {
        NodeTrafficCycle saved = this.getOne(new QueryWrapper<NodeTrafficCycle>().eq("node_id", nodeId));
        if (saved != null) {
            return saved;
        }
        NodeTrafficCycle created = new NodeTrafficCycle();
        created.setNodeId(nodeId);
        created.setUpBytes(0L);
        created.setDownBytes(0L);
        return created;
    }

    /**
     * 当前周期的起点：不晚于 now 的最近一个「重置日 + 重置时刻」；
     * 当月没有该日期（如 31 日遇到 30 天的月份）按月末算
     */
    static long currentCycleStart(long now, int resetDay, LocalTime resetTime) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDateTime current = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone);
        LocalDate today = current.toLocalDate();
        LocalDateTime start = LocalDateTime.of(resetDate(today.getYear(), today.getMonthValue(), resetDay), resetTime);
        if (start.isAfter(current)) {
            LocalDate previous = today.withDayOfMonth(1).minusMonths(1);
            start = LocalDateTime.of(resetDate(previous.getYear(), previous.getMonthValue(), resetDay), resetTime);
        }
        return start.atZone(zone).toInstant().toEpochMilli();
    }

    private static LocalDate resetDate(int year, int month, int resetDay) {
        LocalDate first = LocalDate.of(year, month, 1);
        return first.withDayOfMonth(Math.min(resetDay, first.lengthOfMonth()));
    }

    @Override
    public int getResetDay() {
        try {
            ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", CONFIG_RESET_DAY));
            String value = config != null ? config.getValue() : null;
            if (value == null || value.trim().isEmpty()) {
                return DEFAULT_RESET_DAY;
            }
            return Math.max(1, Math.min(31, Integer.parseInt(value.trim())));
        } catch (Exception e) {
            return DEFAULT_RESET_DAY;
        }
    }

    @Override
    public LocalTime getResetTime() {
        try {
            ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", CONFIG_RESET_TIME));
            String value = config != null ? config.getValue() : null;
            if (value == null || value.trim().isEmpty()) {
                return DEFAULT_RESET_TIME;
            }
            // 前端时间输入框的格式为 HH:mm（部分浏览器会带秒），统一截到分钟
            return LocalTime.parse(value.trim()).withSecond(0).withNano(0);
        } catch (Exception e) {
            return DEFAULT_RESET_TIME;
        }
    }

    @Scheduled(cron = "30 * * * * ?")
    @Override
    public void flush() {
        for (Long nodeId : dirty.toArray(new Long[0])) {
            NodeTrafficCycle state = states.get(nodeId);
            if (state == null) {
                continue;
            }
            synchronized (state) {
                if (!dirty.contains(nodeId)) {
                    continue;
                }
                try {
                    NodeTrafficCycle copy = snapshot(state);
                    if (this.saveOrUpdate(copy)) {
                        state.setId(copy.getId());
                        dirty.remove(nodeId);
                    } else {
                        log.warn("节点周期流量未写入，下次再试: nodeId={}", nodeId);
                    }
                } catch (RuntimeException e) {
                    log.warn("节点周期流量落库失败，下次再试: nodeId={}, {}", nodeId, e.getMessage());
                }
            }
        }
    }

    private NodeTrafficCycle snapshot(NodeTrafficCycle state) {
        NodeTrafficCycle copy = new NodeTrafficCycle();
        copy.setId(state.getId());
        copy.setNodeId(state.getNodeId());
        copy.setCycleStart(state.getCycleStart());
        copy.setUpBytes(state.getUpBytes());
        copy.setDownBytes(state.getDownBytes());
        copy.setLastRawUp(state.getLastRawUp());
        copy.setLastRawDown(state.getLastRawDown());
        copy.setLastBootTime(state.getLastBootTime());
        copy.setUpdatedTime(state.getUpdatedTime());
        return copy;
    }

    @PreDestroy
    private void flushOnShutdown() {
        flush();
    }
}
