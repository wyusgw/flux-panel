package com.admin.common.task;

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
                advanceUserCycle(user, now);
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
                advanceGrantCycle(grant, now);
            }
        } catch (Exception e) {
            log.warn("重置用户隧道流量失败，下次检查时重试", e);
        }
    }

    // The upload transaction calls this while holding the account row lock, before adding any bytes.
    public boolean advanceUserCycle(User user, ZonedDateTime now) {
        long due = userCycleBoundary(user, now);
        return due <= resetAt(user.getLastFlowResetAt())
                || userService.update(null, ResetFlowAsync.<User>resetFlowUpdate(user.getId(), user.getFlowResetTime(), due)
                        .eq(user.getFlowResetClock() != null, "flow_reset_clock", user.getFlowResetClock())
                        .isNull(user.getFlowResetClock() == null, "flow_reset_clock"));
    }

    public boolean advanceGrantCycle(UserTunnel grant, ZonedDateTime now) {
        long due = grantCycleBoundary(grant, now);
        return due <= resetAt(grant.getLastFlowResetAt())
                || userTunnelService.update(null, resetFlowUpdate(grant.getId(), grant.getFlowResetTime(), due));
    }

    public static long userCycleBoundary(User user, ZonedDateTime now) {
        return cycleBoundary(user.getLastFlowResetAt(), user.getFlowResetTime(), resetClock(user.getFlowResetClock()), now);
    }

    public static long grantCycleBoundary(UserTunnel grant, ZonedDateTime now) {
        return cycleBoundary(grant.getLastFlowResetAt(), grant.getFlowResetTime(), LocalTime.MIDNIGHT, now);
    }

    private static long cycleBoundary(Long lastReset, Long day, LocalTime clock, ZonedDateTime now) {
        return day == null || day <= 0 ? resetAt(lastReset) : Math.max(resetAt(lastReset), latestDue(now, day, clock));
    }

    private static long resetAt(Long value) {
        return value == null ? 0L : value;
    }

    private static <T> UpdateWrapper<T> resetFlowUpdate(Number id, Long day, long due) {
        return new UpdateWrapper<T>().eq("id", id).eq("flow_reset_time", day)
                .and(reset -> reset.isNull("last_flow_reset_at").or().lt("last_flow_reset_at", due))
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
        List<User> expiredUsers = userService.list(new QueryWrapper<User>().select("id", "exp_time")
                .ne("role_id", 0).eq("status", 1).le("exp_time", System.currentTimeMillis())
                .inSql("id", "SELECT user_id FROM `forward` WHERE status <> 0"));
        for (User user : expiredUsers) {
            pauseExpired(user.getId(), user.getExpTime(), false);
        }
    }

    public void userTunnel() {
        List<UserTunnel> expiredGrants = userTunnelService.list(new QueryWrapper<UserTunnel>()
                .eq("status", 1).le("exp_time", System.currentTimeMillis()));
        for (UserTunnel grant : expiredGrants) {
            pauseExpired(grant.getId().longValue(), grant.getExpTime(), true);
        }
    }

    private void pauseExpired(Long id, Long expiry, boolean tunnelGrant) {
        try {
            forwardService.pauseExpiredForwards(id, expiry, tunnelGrant);
        } catch (RuntimeException e) {
            log.warn("暂停到期转发失败，记录 {}，隧道授权 {}", id, tunnelGrant, e);
        }
    }
}
