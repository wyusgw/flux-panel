package com.admin.service.impl.task;

import com.admin.common.lang.R;
import com.admin.entity.TaskQueue;
import com.admin.service.TaskHandler;
import org.springframework.stereotype.Component;

/** Completes legacy snapshot jobs without attributing current usage to a past hour. */
@Component
public class StatisticsFlowTaskHandler implements TaskHandler {

    @Override
    public String getTaskType() {
        return "STATISTICS_FLOW";
    }

    @Override
    public String getLabel() {
        return "流量统计";
    }

    @Override
    public long successRetentionMs() {
        return 2L * 60 * 60 * 1000;
    }

    @Override
    public R handle(TaskQueue task) {
        return R.ok("旧版统计任务已结束，小时流量现在随上报写入");
    }
}
