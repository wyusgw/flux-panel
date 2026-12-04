package com.admin.service.impl;

import com.admin.common.lang.R;
import com.admin.entity.Node;
import com.admin.entity.TaskQueue;
import com.admin.entity.TaskQueueNode;
import com.admin.mapper.TaskQueueMapper;
import com.admin.service.NodeService;
import com.admin.service.TaskErrorLogService;
import com.admin.service.TaskHandler;
import com.admin.service.TaskQueueNodeService;
import com.admin.service.TaskQueueService;
import com.admin.service.impl.task.ForwardSyncTaskHandler;
import com.admin.service.impl.task.OrderRenewTaskHandler;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * <p>
 * 通用异步任务重试队列：登记待重试任务，按 taskType 分发给对应 TaskHandler 执行重试。
 * </p>
 *
 * @author QAQ
 * @since 2026-09-24
 */
@Slf4j
@Service
public class TaskQueueServiceImpl extends ServiceImpl<TaskQueueMapper, TaskQueue> implements TaskQueueService {

    @Override
    public List<Long> executingTaskIds() {
        return List.copyOf(inFlight);
    }

    private static final int DISPATCH_BATCH_SIZE = 8;
    private static final long DISPATCH_ERROR_RETRY_MS = 5000L;

    private static final int ERROR_LOG_LIST_LIMIT = 200;

    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_SUCCESS = "SUCCESS";

    private final long serviceStartTime = System.currentTimeMillis();

    private volatile long lastSweepTime = 0L;

    @Resource
    private List<TaskHandler> taskHandlers;

    @Resource
    private TaskErrorLogService taskErrorLogService;

    @Resource
    @Lazy
    private TaskQueueNodeService taskQueueNodeService;

    @Resource
    @Lazy
    private NodeService nodeService;

    private Map<String, TaskHandler> handlerMap;

    @Resource
    private TransactionTemplate transactionTemplate;

    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();

    private final Object wakeupLock = new Object();
    private boolean dispatcherReady;
    private boolean batchRunning;
    private long wakeupVersion;
    private long wakeupAt;
    private ScheduledFuture<?> pendingWakeup;

    private final ScheduledThreadPoolExecutor wakeupExecutor = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "task-queue-wakeup");
        t.setDaemon(true);
        return t;
    });

    private final ExecutorService dispatchExecutor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "task-queue-dispatch");
        t.setDaemon(true);
        return t;
    });

    private final ExecutorService nodeRetryExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "task-queue-node-retry");
        t.setDaemon(true);
        return t;
    });

    @PreDestroy
    private void shutdownDispatchExecutor() {
        synchronized (wakeupLock) {
            dispatcherReady = false;
            wakeupExecutor.shutdownNow();
        }
        nodeRetryExecutor.shutdown();
        dispatchExecutor.shutdown();
    }

    @PostConstruct
    private void initHandlerMap() {
        handlerMap = taskHandlers.stream().collect(Collectors.toMap(TaskHandler::getTaskType, h -> h));
        wakeupExecutor.setRemoveOnCancelPolicy(true);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public Long enqueue(String taskType, String dedupKey, String payload, List<Long> nodeIds, String error) {
        if (taskType == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        // 仅在调用方带着真实报错入队时才登记；无报错的入队（如通知、流量记录的常规排队）不算报错
        if (error != null && !error.isEmpty()) {
            taskErrorLogService.record(taskType, error);
        }
        TaskQueue existing = dedupKey == null ? null
                : this.getOne(new QueryWrapper<TaskQueue>().eq("task_type", taskType).eq("dedup_key", dedupKey));

        TaskQueue item;
        if (existing != null) {
            // Advance the row revision even when two jobs are registered in the same millisecond.
            if (!this.update(new UpdateWrapper<TaskQueue>().eq("id", existing.getId())
                    .setSql("retry_count = CASE WHEN status = 'SUCCESS' THEN 0 ELSE retry_count END")
                    .setSql("updated_time = GREATEST(COALESCE(updated_time, 0) + 1, " + now + ")")
                    .set("status", STATUS_PENDING).set("completed_time", null)
                    .set("payload", payload).set("last_error", error))) {
                return null;
            }
            item = existing;
            taskQueueNodeService.remove(new QueryWrapper<TaskQueueNode>().eq("task_queue_id", item.getId()));
        } else {
            item = new TaskQueue();
            item.setTaskType(taskType);
            item.setDedupKey(dedupKey);
            item.setPayload(payload);
            item.setStatus(STATUS_PENDING);
            item.setRetryCount(0);
            item.setLastError(error);
            item.setCreatedTime(now);
            item.setUpdatedTime(now);
            if (!this.save(item)) {
                return null;
            }
        }

        if (nodeIds != null) {
            for (Long nodeId : nodeIds) {
                if (nodeId == null) continue;
                TaskQueueNode link = new TaskQueueNode();
                link.setTaskQueueId(item.getId());
                link.setNodeId(nodeId);
                if (!taskQueueNodeService.save(link)) {
                    throw new IllegalStateException("任务节点关联写入失败");
                }
            }
        }
        afterCommit(() -> scheduleWakeup(System.currentTimeMillis()));
        return item.getId();
    }

    @Override
    public void dispatch(Long queueId) {
        if (queueId == null) {
            return;
        }
        afterCommit(() -> submitDispatch(queueId));
    }

    private void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private void submitDispatch(Long queueId) {
        dispatchExecutor.submit(() -> {
            try {
                TaskQueue item = this.getById(queueId);
                if (item != null && STATUS_PENDING.equals(item.getStatus())) {
                    TaskHandler handler = handlerMap.get(item.getTaskType());
                    if (item.getRetryCount() != null && item.getRetryCount() > 0 && handler != null && !handler.isRetryable()) {
                        return;
                    }
                    execute(item);
                }
            } catch (Exception e) {
                log.warn("任务队列即时执行异常，队列ID: {}", queueId, e);
            }
        });
    }

    @Override
    public void removeByTypeAndKey(String taskType, String dedupKey) {
        if (taskType == null || dedupKey == null) {
            return;
        }
        TaskQueue existing = this.getOne(new QueryWrapper<TaskQueue>().eq("task_type", taskType).eq("dedup_key", dedupKey));
        if (existing != null) {
            this.removeById(existing.getId());
            taskQueueNodeService.remove(new QueryWrapper<TaskQueueNode>().eq("task_queue_id", existing.getId()));
        }
    }

    @Override
    public R listAll() {
        List<TaskQueue> items = this.list(new QueryWrapper<TaskQueue>().orderByDesc("created_time"));
        if (items.isEmpty()) {
            return R.ok(new ArrayList<>());
        }

        List<Long> taskIds = items.stream().map(TaskQueue::getId).collect(Collectors.toList());
        List<TaskQueueNode> links = taskQueueNodeService.list(new QueryWrapper<TaskQueueNode>().in("task_queue_id", taskIds));
        Map<Long, List<Long>> nodeIdsByTask = new HashMap<>();
        Set<Long> allNodeIds = new HashSet<>();
        for (TaskQueueNode link : links) {
            nodeIdsByTask.computeIfAbsent(link.getTaskQueueId(), k -> new ArrayList<>()).add(link.getNodeId());
            allNodeIds.add(link.getNodeId());
        }
        Map<Long, String> nodeNameMap = new HashMap<>();
        for (Long nodeId : allNodeIds) {
            Node node = nodeService.getNodeById(nodeId);
            if (node != null) {
                nodeNameMap.put(nodeId, node.getName());
            }
        }

        List<Map<String, Object>> result = items.stream().map(item -> {
            Map<String, Object> row = new HashMap<>();
            row.put("id", item.getId());
            row.put("taskType", item.getTaskType());
            TaskHandler handler = handlerMap.get(item.getTaskType());
            row.put("taskTypeLabel", handler != null ? handler.getLabel() : item.getTaskType());
            row.put("summary", extractSummary(item.getPayload()));
            List<Long> nodeIds = nodeIdsByTask.getOrDefault(item.getId(), Collections.emptyList());
            List<String> nodeNames = nodeIds.stream()
                    .map(id -> nodeNameMap.getOrDefault(id, "节点#" + id))
                    .collect(Collectors.toList());
            row.put("nodeNames", nodeNames);
            row.put("status", item.getStatus());
            boolean manualRetryAllowed = handler != null && handler.isRetryable();
            row.put("manualRetryAllowed", manualRetryAllowed);
            row.put("retryCount", item.getRetryCount());
            row.put("lastError", item.getLastError());
            row.put("createdTime", item.getCreatedTime());
            row.put("updatedTime", item.getUpdatedTime());
            row.put("completedTime", item.getCompletedTime());
            return row;
        }).collect(Collectors.toList());

        return R.ok(result);
    }

    private String extractSummary(String payload) {
        if (payload == null || payload.isEmpty()) {
            return "";
        }
        try {
            JSONObject json = JSONObject.parseObject(payload);
            String summary = json.getString("summary");
            return summary != null ? summary : payload;
        } catch (Exception e) {
            return payload;
        }
    }

    @Override
    public R retryOne(Long queueId) {
        TaskQueue item = this.getById(queueId);
        if (item == null) {
            return R.err("记录不存在（可能已经被清理）");
        }
        if (STATUS_SUCCESS.equals(item.getStatus())) {
            return R.ok("该任务已经重试成功，无需再次处理");
        }
        TaskHandler handler = handlerMap.get(item.getTaskType());
        if (handler == null || !handler.isRetryable()) {
            return R.err("该任务不支持手动重试，请由用户重新提交");
        }
        return execute(item);
    }

    @Override
    public void retryByNodeId(Long nodeId, Set<Long> alreadyDispatched) {
        if (nodeId == null) {
            return;
        }
        nodeRetryExecutor.submit(() -> {
            try {
                retryPendingNodeTasks(nodeId, alreadyDispatched);
            } catch (Exception e) {
                log.warn("节点 {} 上线后重试任务队列异常: {}", nodeId, e.getMessage(), e);
            }
        });
    }

    private void retryPendingNodeTasks(Long nodeId, Set<Long> alreadyDispatched) {
        List<TaskQueueNode> links = taskQueueNodeService.list(new QueryWrapper<TaskQueueNode>().eq("node_id", nodeId));
        if (links.isEmpty()) {
            return;
        }
        Set<Long> taskIds = links.stream().map(TaskQueueNode::getTaskQueueId).collect(Collectors.toSet());
        taskIds.removeAll(alreadyDispatched);
        if (taskIds.isEmpty()) {
            return;
        }
        List<TaskQueue> items = this.listByIds(taskIds).stream()
                .filter(item -> STATUS_PENDING.equals(item.getStatus()))
                // Release abandoned exit ports before attempting to install any new listeners.
                .sorted(Comparator.comparingInt(item -> item.getDedupKey() != null
                        && item.getDedupKey().startsWith(ForwardSyncTaskHandler.INGRESS_CLEANUP_PREFIX) ? 0 : 1))
                .collect(Collectors.toList());
        for (TaskQueue item : items) {
            execute(item);
        }
    }

    @Override
    public List<String> pendingForwardPayloads(Long nodeId, String keyPrefix) {
        return baseMapper.pendingForwardPayloads(nodeId, keyPrefix);
    }

    @Override
    public void wakePendingTasks() {
        synchronized (wakeupLock) {
            dispatcherReady = !wakeupExecutor.isShutdown();
        }
        scheduleWakeup(System.currentTimeMillis());
    }

    private void scheduleWakeup(long runAt) {
        synchronized (wakeupLock) {
            if (!dispatcherReady || batchRunning || (pendingWakeup != null && wakeupAt <= runAt)) {
                return;
            }
            if (pendingWakeup != null) {
                pendingWakeup.cancel(false);
            }
            long version = ++wakeupVersion;
            wakeupAt = runAt;
            pendingWakeup = wakeupExecutor.schedule(() -> dispatchDueTasks(version),
                    Math.max(0L, runAt - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
        }
    }

    private void dispatchDueTasks(long version) {
        synchronized (wakeupLock) {
            if (!dispatcherReady || version != wakeupVersion) {
                return;
            }
            pendingWakeup = null;
        }

        try {
            long now = System.currentTimeMillis();
            List<Long> busyIds = new ArrayList<>(inFlight);
            List<TaskQueue> due = this.list(automaticTasks(busyIds).le("next_run_at", now)
                    .orderByAsc("next_run_at", "id").last("LIMIT " + DISPATCH_BATCH_SIZE));
            if (due.isEmpty()) {
                List<Long> next = this.listObjs(automaticTasks(busyIds).select("next_run_at").gt("next_run_at", now)
                        .orderByAsc("next_run_at").last("LIMIT 1"), value -> ((Number) value).longValue());
                lastSweepTime = System.currentTimeMillis();
                if (!next.isEmpty()) {
                    scheduleWakeup(next.getFirst());
                }
                return;
            }
            lastSweepTime = System.currentTimeMillis();
            dispatchBatch(due);
        } catch (RuntimeException e) {
            log.warn("任务队列查询待执行任务失败", e);
            scheduleWakeup(System.currentTimeMillis() + DISPATCH_ERROR_RETRY_MS);
        }
    }

    private QueryWrapper<TaskQueue> automaticTasks(List<Long> busyIds) {
        return new QueryWrapper<TaskQueue>().eq("status", STATUS_PENDING)
                .in("task_type", handlerMap.keySet())
                .notIn(!busyIds.isEmpty(), "id", busyIds)
                .and(TaskQueueServiceImpl::autoRetryCondition);
    }

    private void dispatchBatch(List<TaskQueue> due) {
        synchronized (wakeupLock) {
            if (!dispatcherReady) {
                return;
            }
            batchRunning = true;
            // 本批完成后会重新查询，期间的入队通知由这次查询一并处理。
            if (pendingWakeup != null) {
                pendingWakeup.cancel(false);
                pendingWakeup = null;
                wakeupVersion++;
            }
        }

        AtomicInteger remaining = new AtomicInteger(due.size());
        AtomicBoolean dispatchFailed = new AtomicBoolean();
        for (TaskQueue item : due) {
            dispatchExecutor.submit(() -> {
                try {
                    execute(item);
                } catch (RuntimeException e) {
                    dispatchFailed.set(true);
                    log.warn("任务队列自动执行异常，队列ID: {}", item.getId(), e);
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        synchronized (wakeupLock) {
                            batchRunning = false;
                        }
                        scheduleWakeup(System.currentTimeMillis() + (dispatchFailed.get() ? DISPATCH_ERROR_RETRY_MS : 0));
                    }
                }
            });
        }
    }

    private static void autoRetryCondition(QueryWrapper<TaskQueue> query) {
        query.lt("retry_count", MAX_AUTO_RETRY).or(expiryRenewal ->
                expiryRenewal.eq("task_type", OrderRenewTaskHandler.TASK_TYPE)
                        .apply("dedup_key NOT LIKE {0}", "%:traffic"));
    }

    private static boolean isExpiryRenewal(TaskQueue item) {
        return OrderRenewTaskHandler.TASK_TYPE.equals(item.getTaskType())
                && item.getDedupKey() != null && !item.getDedupKey().endsWith(":traffic");
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void purgeExpiredSuccess() {
        long now = System.currentTimeMillis();
        for (TaskHandler handler : taskHandlers) {
            long cutoff = now - handler.successRetentionMs();
            List<TaskQueue> expired = this.list(new QueryWrapper<TaskQueue>()
                    .eq("task_type", handler.getTaskType())
                    .eq("status", STATUS_SUCCESS).lt("completed_time", cutoff));
            if (expired.isEmpty()) {
                continue;
            }
            for (TaskQueue item : expired) {
                if (this.remove(new QueryWrapper<TaskQueue>().eq("id", item.getId())
                        .eq("status", STATUS_SUCCESS).lt("completed_time", cutoff))) {
                    taskQueueNodeService.remove(new QueryWrapper<TaskQueueNode>().eq("task_queue_id", item.getId()));
                }
            }
        }
    }

    @Override
    public R getHealth() {
        long now = System.currentTimeMillis();
        // 服务刚启动、还没到第一次定时扫描的时间点时，不应该被误判为"异常"
        boolean warmingUp = lastSweepTime == 0 && (now - serviceStartTime) < RECONCILE_INTERVAL_MS;
        boolean running = warmingUp || (lastSweepTime > 0 && (now - lastSweepTime) <= RECONCILE_INTERVAL_MS * 2);

        Map<String, Object> result = new HashMap<>();
        result.put("running", running);
        result.put("serviceStartTime", serviceStartTime);
        result.put("lastSweepTime", lastSweepTime > 0 ? lastSweepTime : null);
        // 统计全部按队列里的真实状态得出，不依赖入队动作：
        // queued=尚未失败过的排队任务，retrying=失败过、等待自动重试，exhausted=失败且已达自动重试上限，
        // successLastHour=近一小时内真正执行成功的任务数
        long queued = this.count(new QueryWrapper<TaskQueue>().eq("status", STATUS_PENDING).eq("retry_count", 0));
        long exhausted = this.count(new QueryWrapper<TaskQueue>().eq("status", STATUS_PENDING)
                .ge("retry_count", MAX_AUTO_RETRY)
                .and(query -> query.ne("task_type", OrderRenewTaskHandler.TASK_TYPE).or()
                        .isNull("dedup_key").or().apply("dedup_key LIKE {0}", "%:traffic")));
        long retrying = this.count(new QueryWrapper<TaskQueue>().eq("status", STATUS_PENDING)
                .gt("retry_count", 0).and(TaskQueueServiceImpl::autoRetryCondition));
        long successLastHour = this.count(new QueryWrapper<TaskQueue>().eq("status", STATUS_SUCCESS)
                .ge("completed_time", now - 60 * 60 * 1000L));
        result.put("queuedCount", queued);
        result.put("retryingCount", retrying);
        result.put("exhaustedCount", exhausted);
        result.put("successLastHour", successLastHour);
        result.put("maxAutoRetry", MAX_AUTO_RETRY);
        result.put("errorLogCount", taskErrorLogService.countAll());
        result.put("errorLogRetentionDays", taskErrorLogService.getRetentionDays());
        return R.ok(result);
    }

    /** 队列类别：key、展示名、包含的任务类型。订单类别包含自动续费（ORDER_RENEW）和手动购买（ORDER_PURCHASE） */
    private static final String[][] CATEGORIES = {
            {"telegram", "Telegram 消息队列", "TELEGRAM_NOTIFY"},
            {"flow", "流量消费队列", "USER_FLOW_RECORD,NODE_FLOW_RECORD"},
            {"statistics", "统计队列", "STATISTICS_FLOW"},
            {"order", "订单队列", "ORDER_RENEW,ORDER_PURCHASE"},
            {"forward", "转发同步队列", "FORWARD_SYNC"}
    };

    @Override
    public R getOverview() {
        long now = System.currentTimeMillis();
        List<TaskQueue> all = this.list(new QueryWrapper<TaskQueue>());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String[] category : CATEGORIES) {
            Set<String> types = new HashSet<>(java.util.Arrays.asList(category[2].split(",")));
            long queued = 0, retrying = 0, exhausted = 0, successLastHour = 0;
            Long lastActive = null;
            Long oldestPendingCreated = null;
            TaskQueue lastFailed = null;
            for (TaskQueue item : all) {
                if (!types.contains(item.getTaskType())) {
                    continue;
                }
                long updated = item.getUpdatedTime() == null ? 0L : item.getUpdatedTime();
                if (lastActive == null || updated > lastActive) {
                    lastActive = updated;
                }
                int failures = item.getRetryCount() == null ? 0 : item.getRetryCount();
                if (STATUS_SUCCESS.equals(item.getStatus())) {
                    if (item.getCompletedTime() != null && now - item.getCompletedTime() <= 60 * 60 * 1000L) {
                        successLastHour++;
                    }
                    continue;
                }
                if (item.getCreatedTime() != null && (oldestPendingCreated == null || item.getCreatedTime() < oldestPendingCreated)) {
                    oldestPendingCreated = item.getCreatedTime();
                }
                if (failures >= MAX_AUTO_RETRY && !isExpiryRenewal(item)) {
                    exhausted++;
                } else if (failures > 0) {
                    retrying++;
                } else {
                    queued++;
                }
                if (item.getLastError() != null && (lastFailed == null || updated > lastFailed.getUpdatedTime())) {
                    lastFailed = item;
                }
            }
            Map<String, Object> row = new HashMap<>();
            row.put("key", category[0]);
            row.put("label", category[1]);
            row.put("queuedCount", queued);
            row.put("retryingCount", retrying);
            row.put("exhaustedCount", exhausted);
            row.put("successLastHour", successLastHour);
            // 占用时间：最早一条仍未完成的作业已经等待了多久，没有待处理作业则为 0
            row.put("oldestWaitMs", oldestPendingCreated != null ? now - oldestPendingCreated : 0L);
            row.put("lastError", lastFailed != null ? lastFailed.getLastError() : null);
            row.put("lastActiveTime", lastActive);
            rows.add(row);
        }
        return R.ok(rows);
    }

    @Override
    public R listErrorLogs() {
        List<Map<String, Object>> rows = taskErrorLogService.listRecent(ERROR_LOG_LIST_LIMIT).stream().map(entry -> {
            Map<String, Object> row = new HashMap<>();
            row.put("id", entry.getId());
            row.put("taskType", entry.getTaskType());
            TaskHandler handler = handlerMap.get(entry.getTaskType());
            row.put("taskTypeLabel", handler != null ? handler.getLabel() : entry.getTaskType());
            row.put("error", entry.getError());
            row.put("createdTime", entry.getCreatedTime());
            return row;
        }).collect(Collectors.toList());
        return R.ok(rows);
    }

    /**
     * 执行一次任务：交给对应 taskType 的 TaskHandler，并由这里统一落状态——
     * 成功转 SUCCESS（保留供查看，节点关联保留不删）；失败（处理器返回非 0、返回 null 或抛异常）累加重试次数、
     * 记录最新错误并登记一条报错日志。「报错日志/报错数量」只会在这里的失败分支写入。
     */
    private R execute(TaskQueue item) {
        // 同一条队列项同一时刻只允许一个线程在执行（即时执行、定时兜底、节点上线触发、手动重试可能撞车）
        if (!inFlight.add(item.getId())) {
            return R.ok("该任务正在处理中");
        }
        try {
            // 定时扫描等调用方拿到的是之前查出来的记录，排队期间任务可能已被别的线程处理过。
            // 必须重新确认：重复执行购买会多扣一次钱。失败的任务状态仍是 PENDING，所以还要比较重试次数
            TaskQueue latest = this.getById(item.getId());
            if (latest == null || !STATUS_PENDING.equals(latest.getStatus())
                    || !Objects.equals(latest.getUpdatedTime(), item.getUpdatedTime())
                    || !Objects.equals(latest.getRetryCount(), item.getRetryCount())) {
                return R.ok("该任务已被处理");
            }
            TaskHandler handler = handlerMap.get(item.getTaskType());
            if (handler == null) {
                return R.err("未知的任务类型: " + item.getTaskType());
            }
            R result;
            try {
                result = handler.requiresAtomicCompletion()
                        ? transactionTemplate.execute(status -> {
                            R handled = handler.handle(latest);
                            if (handled == null || handled.getCode() != 0 || !markSuccess(latest)) {
                                status.setRollbackOnly();
                                return handled != null && handled.getCode() != 0 ? handled : R.err("任务完成状态未写入");
                            }
                            return handled;
                        })
                        : handler.handle(latest);
            } catch (Throwable e) {
                log.warn("任务处理器抛出异常，队列ID: {}", item.getId(), e);
                result = R.err("处理异常: " + e.getMessage());
            }
            if (result != null && result.getCode() == 0) {
                if (!handler.requiresAtomicCompletion() && !markSuccess(latest)) {
                    return R.err("任务已被替换或移除");
                }
            } else {
                markFailed(latest, result != null ? result.getMsg() : null, handler.isRetryable());
            }
            return result != null ? result : R.err("未知错误");
        } finally {
            inFlight.remove(item.getId());
            scheduleWakeup(System.currentTimeMillis());
        }
    }

    private UpdateWrapper<TaskQueue> pendingRevision(TaskQueue item) {
        return new UpdateWrapper<TaskQueue>().eq("id", item.getId()).eq("status", STATUS_PENDING)
                .eq(item.getUpdatedTime() != null, "updated_time", item.getUpdatedTime())
                .isNull(item.getUpdatedTime() == null, "updated_time");
    }

    private boolean markSuccess(TaskQueue item) {
        long now = System.currentTimeMillis();
        // MyBatis-Plus 的 updateById 会跳过 null 字段，无法清空 last_error，这里统一用 UpdateWrapper
        return this.update(pendingRevision(item)
                .set("status", STATUS_SUCCESS)
                .setSql("updated_time = GREATEST(COALESCE(updated_time, 0) + 1, " + now + ")")
                .set("completed_time", now)
                .set("last_error", null));
    }

    private void markFailed(TaskQueue item, String msg, boolean retryable) {
        String error = (msg == null || msg.isEmpty()) ? "未知错误" : msg;
        int failures = (item.getRetryCount() == null ? 0 : item.getRetryCount()) + 1;
        boolean updated = this.update(pendingRevision(item)
                // 不允许自动重试的任务直接记到重试上限，之后不会再被自动触发
                .set("retry_count", retryable ? failures : Math.max(failures, MAX_AUTO_RETRY))
                .set("last_error", error)
                .setSql("updated_time = GREATEST(COALESCE(updated_time, 0) + 1, " + System.currentTimeMillis() + ")"));
        if (updated) {
            taskErrorLogService.record(item.getTaskType(), error);
        }
    }
}
