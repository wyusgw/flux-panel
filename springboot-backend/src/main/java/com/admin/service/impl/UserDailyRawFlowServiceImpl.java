package com.admin.service.impl;

import com.admin.entity.UserDailyRawFlow;
import com.admin.mapper.UserDailyRawFlowMapper;
import com.admin.service.UserDailyRawFlowService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Service
public class UserDailyRawFlowServiceImpl extends ServiceImpl<UserDailyRawFlowMapper, UserDailyRawFlow> implements UserDailyRawFlowService {

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Override
    public void recordRaw(Integer userId, long rawBytes) {
        recordRaw(userId, LocalDate.now().format(DAY_FORMAT), rawBytes);
    }

    @Override
    public void recordRaw(Integer userId, String day, long rawBytes) {
        if (userId == null || day == null || rawBytes <= 0) return;
        if (baseMapper.addRaw(userId, day, rawBytes, System.currentTimeMillis()) < 1) {
            throw new IllegalStateException("用户流量统计写入失败");
        }
    }

    @Override
    public long[] getTodayAndYesterday(Integer userId) {
        if (userId == null) return new long[]{0L, 0L};
        String today = LocalDate.now().format(DAY_FORMAT);
        String yesterday = LocalDate.now().minusDays(1).format(DAY_FORMAT);

        UserDailyRawFlow todayRecord = this.getOne(new QueryWrapper<UserDailyRawFlow>()
                .eq("user_id", userId).eq("day", today));
        UserDailyRawFlow yesterdayRecord = this.getOne(new QueryWrapper<UserDailyRawFlow>()
                .eq("user_id", userId).eq("day", yesterday));

        return new long[]{
                todayRecord != null && todayRecord.getRawBytes() != null ? todayRecord.getRawBytes() : 0L,
                yesterdayRecord != null && yesterdayRecord.getRawBytes() != null ? yesterdayRecord.getRawBytes() : 0L
        };
    }

    @Override
    public java.util.List<UserDailyRawFlow> listByDay(String day) {
        return this.list(new QueryWrapper<UserDailyRawFlow>().eq("day", day));
    }
}
