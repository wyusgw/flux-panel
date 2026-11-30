package com.admin.common.task;


import com.admin.entity.StatisticsFlow;
import com.admin.mapper.StatisticsFlowMapper;
import com.admin.entity.UserDailyRawFlow;
import com.admin.service.StatisticsFlowService;
import com.admin.service.UserDailyRawFlowService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Slf4j
@Configuration
@EnableScheduling
public class StatisticsFlowAsync {

    @Resource
    StatisticsFlowMapper statisticsFlowMapper;

    @Resource
    StatisticsFlowService statisticsFlowService;

    @Resource
    UserDailyRawFlowService userDailyRawFlowService;

    @Scheduled(cron = "0 0 * * * ?")
    public void statistics_flow() {
        long nowMs = System.currentTimeMillis();
        long cutoffMs = nowMs - 48L * 60 * 60 * 1000;
        statisticsFlowMapper.pruneHourlyFlow(cutoffMs);
        statisticsFlowService.remove(
                new LambdaQueryWrapper<StatisticsFlow>()
                        .lt(StatisticsFlow::getCreatedTime, cutoffMs)
        );

        // 顺带清理 3 天前的每日原始流量记录（"统计数据"弹窗只需要今日/昨日，留 3 天余量足够）
        String keepFromDay = LocalDate.now().minusDays(3).format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        userDailyRawFlowService.remove(
                new LambdaQueryWrapper<UserDailyRawFlow>()
                        .lt(UserDailyRawFlow::getDay, keepFromDay)
        );
    }
}
