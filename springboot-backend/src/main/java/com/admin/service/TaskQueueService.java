package com.admin.service;

import com.admin.common.lang.R;
import com.admin.entity.TaskQueue;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;
import java.util.Set;

public interface TaskQueueService extends IService<TaskQueue> {

    /** 通用自动重试上限；到期续费由处理器在续费期限结束时收尾。 */
    int MAX_AUTO_RETRY = 20;

    List<Long> executingTaskIds();

    long RECONCILE_INTERVAL_MS = 5 * 60 * 1000L;

    /**
     * 登记一条待重试任务。dedupKey 非空时，同一 taskType+dedupKey 已有记录会被覆盖更新（不会重复插入）；
     * dedupKey 为空则总是新插入一条。nodeIds 为该任务关联的节点（节点上线时会触发对应任务重试），可为空。
     */
    Long enqueue(String taskType, String dedupKey, String payload, List<Long> nodeIds, String error);

    /**
     * 异步立即执行一条已登记的队列项（不阻塞调用方）。若当前处于数据库事务中，会等事务提交后再执行，
     * 事务回滚则不会执行——避免后台线程查不到尚未提交的记录，或执行了已被回滚的业务的副作用。
     * 用于需要主动下发的任务，不受自动重试退避限制。
     */
    void dispatch(Long queueId);

    /**
     * 按 taskType+dedupKey 移除一条待重试任务（连同其节点关联），任务已完成（如转发被删除）时调用
     */
    void removeByTypeAndKey(String taskType, String dedupKey);

    /**
     * 获取队列列表（管理员查看，附带任务类型展示名称、关联节点名称等信息）
     */
    R listAll();

    /**
     * 管理员手动触发单条重试
     */
    R retryOne(Long queueId);

    /**
     * 某个节点重新上线时调用：在后台依序重试与该节点关联的队列项
     */
    void retryByNodeId(Long nodeId, Set<Long> alreadyDispatched);

    List<String> pendingForwardPayloads(Long nodeId, String keyPrefix);

    /**
     * 启动或重新唤醒自动重试调度，恢复数据库中已有的待处理任务。
     */
    void wakePendingTasks();

    /**
     * 队列总体运行状态：服务是否还在正常运行（定时兜底扫描是否按预期节奏执行）、
     * 最近一次扫描时间、服务启动时间
     */
    R getHealth();

    /**
     * 当前作业详情：按队列类别（Telegram 消息、流量消费、统计、订单、转发同步）各一行，
     * 给出排队中/重试中/已达上限数量、近一小时成功数、最近一次错误和活动时间
     */
    R getOverview();

    /**
     * 保留期内的报错日志明细（管理员点击「X日内报错数量」查看，附带任务类型展示名称），按时间倒序，最多 200 条
     */
    R listErrorLogs();

    /**
     * 定时清理：删除超过 24 小时的 SUCCESS 记录（连同其节点关联），避免队列表无限增长
     */
    void purgeExpiredSuccess();
}
