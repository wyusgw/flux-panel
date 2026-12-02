package com.admin.common.task;

import com.admin.service.impl.task.OrderRenewTaskHandler;
import com.admin.entity.PackagePlan;
import com.admin.entity.User;
import com.admin.entity.TaskQueue;
import com.admin.service.TaskQueueService;
import com.alibaba.fastjson.JSONObject;
import com.admin.service.PackagePlanService;
import com.admin.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.List;

/**
 * 为开启自动续费且即将到期或流量用尽的用户登记订单续费任务。
 */
@Slf4j
@Configuration
@EnableScheduling
public class AutoRenewAsync {

    // 永久套餐到期时间哨兵值，与购买套餐一致（9999-09-09 08:09:09）；旧的 2099-12-31 也远在提醒 / 续费窗口之外，同样不会被处理
    private static final long PERMANENT_EXP_TIME = com.admin.entity.PackagePlan.PERMANENT_EXP_TIME;
    private static final long RENEW_WINDOW_MS = PackagePlan.MAX_AUTO_RENEW_LEAD_MS;

    @Resource
    UserService userService;

    @Resource
    TaskQueueService taskQueueService;

    @Resource
    PackagePlanService packagePlanService;

    @Scheduled(cron = "0 */5 * * * ?")
    @EventListener(ApplicationReadyEvent.class)
    public void autoRenew() {
        long now = System.currentTimeMillis();
        queueRenewals(renewableUsers().isNotNull("exp_time")
                .lt("exp_time", now + RENEW_WINDOW_MS)
                .ge("exp_time", now - OrderRenewTaskHandler.GIVE_UP_AFTER_EXPIRY_MS)
                .ne("exp_time", PERMANENT_EXP_TIME), false);
    }

    @Scheduled(cron = "35 * * * * ?")
    public void renewExhaustedTraffic() {
        queueRenewals(renewableUsers().gt("flow", 0).ne("flow", User.UNLIMITED_TRAFFIC_GB)
                .apply("CAST(COALESCE(in_flow, 0) AS DECIMAL(30,0)) + COALESCE(out_flow, 0) >= CAST(flow AS DECIMAL(30,0)) * {0}",
                        User.BYTES_PER_GB), true);
    }

    private QueryWrapper<User> renewableUsers() {
        return new QueryWrapper<User>().eq("auto_renew", 1).isNotNull("package_id");
    }

    private void queueRenewals(QueryWrapper<User> query, boolean exhaustedTraffic) {
        try {
            for (User user : userService.list(query)) {
                if (User.disabledByAdmin(user)) {
                    continue;
                }
                try {
                    queueRenewal(user, exhaustedTraffic);
                } catch (Exception e) {
                    log.warn("用户[{}]自动续费登记队列异常: {}", user.getId(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("自动续费任务执行异常", e);
        }
    }

    private void queueRenewal(User user, boolean exhaustedTraffic) {
        PackagePlan plan = packagePlanService.getById(user.getPackageId());
        if (plan == null || (!exhaustedTraffic && !plan.isTimeRenewalDue(user.getExpTime(), System.currentTimeMillis()))) {
            return;
        }
        String dedupKey = user.getId() + ":" + user.getPackageId() + ":"
                + (exhaustedTraffic ? "traffic" : user.getExpTime());
        QueryWrapper<TaskQueue> taskQuery = new QueryWrapper<TaskQueue>()
                .eq("task_type", OrderRenewTaskHandler.TASK_TYPE).eq("dedup_key", dedupKey).eq("status", "PENDING");
        if (exhaustedTraffic) {
            // 每个用户保留一个流量续费任务。成功后再次用尽流量可以重新登记。
            TaskQueue pending = taskQueueService.getOne(taskQuery);
            if (pending != null) {
                if (pending.getUpdatedTime() != null && System.currentTimeMillis() - pending.getUpdatedTime() >= RENEW_WINDOW_MS) {
                    taskQueueService.dispatch(pending.getId());
                }
                return;
            }
        } else if (taskQueueService.count(taskQuery) > 0) {
            return;
        }
        // A completed row can represent a skip while auto-renew was disabled. A real renewal
        // changes the expiry under the account lock, so the old task still cannot charge twice.

        JSONObject payload = new JSONObject();
        payload.put("userId", user.getId());
        payload.put("expTime", user.getExpTime());
        payload.put("packageId", user.getPackageId());
        payload.put("exhaustedTraffic", exhaustedTraffic);
        payload.put("summary", "用户「" + user.getUser() + "」自动续费套餐「"
                + plan.getName() + "」");
        Long queueId = taskQueueService.enqueue(OrderRenewTaskHandler.TASK_TYPE, dedupKey,
                payload.toJSONString(), Collections.emptyList(), null);
        taskQueueService.dispatch(queueId);
    }
}
