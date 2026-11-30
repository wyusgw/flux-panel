package com.admin.mapper;

import com.admin.entity.UserDailyRawFlow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface UserDailyRawFlowMapper extends BaseMapper<UserDailyRawFlow> {
    @Insert("INSERT INTO user_daily_raw_flow (user_id, `day`, raw_bytes, updated_time) "
            + "VALUES (#{id}, #{day}, #{bytes}, #{now}) "
            + "ON DUPLICATE KEY UPDATE raw_bytes = raw_bytes + VALUES(raw_bytes), "
            + "updated_time = GREATEST(updated_time, VALUES(updated_time))")
    int addRaw(@Param("id") Integer id, @Param("day") String day,
               @Param("bytes") long rawBytes, @Param("now") long now);
}
