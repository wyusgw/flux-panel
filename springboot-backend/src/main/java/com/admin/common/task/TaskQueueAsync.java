package com.admin.common.task;

import com.admin.service.ForwardService;
import com.admin.service.TaskQueueService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import javax.annotation.Resource;

/**
 * 启动时恢复任务队列，运行期间低频唤醒调度器以补偿漏掉的通知。
 */
@Slf4j
@Configuration
@EnableScheduling
public class TaskQueueAsync {

    @Resource
    private TaskQueueService taskQueueService;

    @Resource
    @Lazy
    private ForwardService forwardService;

    @Scheduled(cron = "15 */5 * * * ?")
    @EventListener(ApplicationReadyEvent.class)
    public void queueLegacyDeviceRules() {
        try {
            forwardService.queueLegacyDeviceSync();
        } catch (Exception e) {
            log.warn("登记旧版设备组规则同步失败，下次扫描时重试", e);
        }
    }

    @Scheduled(fixedDelay = TaskQueueService.RECONCILE_INTERVAL_MS, initialDelay = TaskQueueService.RECONCILE_INTERVAL_MS)
    @EventListener(ApplicationReadyEvent.class)
    public void retryPending() {
        taskQueueService.wakePendingTasks();
    }

    /**
     * 清理超过 24 小时的 SUCCESS 记录，避免队列表无限增长；不需要很高频率，每 30 分钟扫一次即可
     */
    @Scheduled(cron = "0 */30 * * * ?")
    public void purgeExpiredSuccess() {
        try {
            taskQueueService.purgeExpiredSuccess();
        } catch (Exception e) {
            log.warn("任务队列成功记录清理异常", e);
        }
    }
}
