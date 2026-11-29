package com.admin.common.task;

import com.admin.common.lang.R;
import com.admin.entity.Forward;
import com.admin.entity.User;
import com.admin.entity.UserTunnel;
import com.admin.service.ForwardService;
import com.admin.service.UserService;
import com.admin.service.UserTunnelService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import javax.annotation.Resource;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.List;

@Slf4j
@Configuration
@EnableScheduling
public class ResetFlowAsync {

    @Resource
    UserService userService;

    @Resource
    UserTunnelService userTunnelService;

    @Resource
    ForwardService forwardService;

    @Scheduled(cron = "5 * * * * ?")
    @EventListener(ApplicationReadyEvent.class)
    public void resetDueFlows() {
        ZonedDateTime now = ZonedDateTime.now();
        resetUserFlow(now);
        resetUserTunnelFlow(now);
    }

    private void resetUserFlow(ZonedDateTime now) {
        try {
            List<User> users = userService.list(new QueryWrapper<User>().select("id", "flow_reset_time",
                    "flow_reset_clock", "last_flow_reset_at").gt("flow_reset_time", 0));
            for (User user : users) {
                long due = latestDue(now, user.getFlowResetTime(), resetClock(user.getFlowResetClock()));
                if (due > user.getLastFlowResetAt()) {
                    userService.update(null, ResetFlowAsync.<User>resetFlowUpdate(user.getId(), user.getFlowResetTime(), due)
                            .eq("flow_reset_clock", user.getFlowResetClock()));
                }
            }
        } catch (Exception e) {
            log.warn("重置用户流量失败，下次检查时重试", e);
        }
    }

    private void resetUserTunnelFlow(ZonedDateTime now) {
        try {
            List<UserTunnel> grants = userTunnelService.list(new QueryWrapper<UserTunnel>()
                    .select("id", "flow_reset_time", "last_flow_reset_at").gt("flow_reset_time", 0));
            for (UserTunnel grant : grants) {
                long due = latestDue(now, grant.getFlowResetTime(), LocalTime.MIDNIGHT);
                if (due > grant.getLastFlowResetAt()) {
                    userTunnelService.update(null, resetFlowUpdate(grant.getId(), grant.getFlowResetTime(), due));
                }
            }
        } catch (Exception e) {
            log.warn("重置用户隧道流量失败，下次检查时重试", e);
        }
    }

    private static <T> UpdateWrapper<T> resetFlowUpdate(Number id, Long day, long due) {
        return new UpdateWrapper<T>().eq("id", id).eq("flow_reset_time", day)
                .lt("last_flow_reset_at", due)
                .set("in_flow", 0L).set("out_flow", 0L).set("last_flow_reset_at", due);
    }

    private static LocalTime resetClock(String value) {
        try {
            return value == null ? LocalTime.MIDNIGHT : LocalTime.parse(value);
        } catch (DateTimeParseException e) {
            return LocalTime.MIDNIGHT;
        }
    }

    static long latestDue(ZonedDateTime now, long day, LocalTime time) {
        YearMonth month = YearMonth.from(now);
        ZonedDateTime boundary = monthlyBoundary(month, now, day, time);
        if (boundary.isAfter(now)) {
            boundary = monthlyBoundary(month.minusMonths(1), now, day, time);
        }
        return boundary.toInstant().toEpochMilli();
    }

    private static ZonedDateTime monthlyBoundary(YearMonth month, ZonedDateTime now, long day, LocalTime time) {
        return month.atDay((int) Math.min(day, month.lengthOfMonth())).atTime(time).atZone(now.getZone());
    }

    @Scheduled(cron = "20 * * * * ?")
    public void pauseExpiredForwards() {
        user();
        userTunnel();
    }

    public void user() {
        List<User> expiredUsers = userService.list(new QueryWrapper<User>()
                .ne("role_id", 0).eq("status", 1).le("exp_time", System.currentTimeMillis()));
        for (User user : expiredUsers) {
            if (pauseAllForwards(new QueryWrapper<Forward>().eq("user_id", user.getId()))) {
                userService.update(null, new UpdateWrapper<User>().eq("id", user.getId())
                        .eq("status", 1).eq("exp_time", user.getExpTime())
                        .set("status", 0).set("disable_reason", User.DISABLE_REASON_EXPIRED));
            }
        }
    }

    public void userTunnel() {
        List<UserTunnel> expiredGrants = userTunnelService.list(new QueryWrapper<UserTunnel>()
                .eq("status", 1).le("exp_time", System.currentTimeMillis()));
        for (UserTunnel grant : expiredGrants) {
            if (pauseAllForwards(new QueryWrapper<Forward>()
                    .eq("user_id", grant.getUserId()).eq("tunnel_id", grant.getTunnelId()))) {
                userTunnelService.update(null, new UpdateWrapper<UserTunnel>().eq("id", grant.getId())
                        .eq("status", 1).eq("exp_time", grant.getExpTime()).set("status", 0));
            }
        }
    }

    private boolean pauseAllForwards(QueryWrapper<Forward> query) {
        boolean saved = true;
        for (Forward forward : forwardService.list(query)) {
            R result = forwardService.pauseForwardForPolicy(forward.getId(), null);
            if (result.getCode() != 0) {
                saved = false;
                log.warn("到期规则 {} 暂停失败: {}", forward.getId(), result.getMsg());
            }
        }
        return saved;
    }
}
