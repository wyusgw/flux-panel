package com.admin.mapper;

import com.admin.entity.NodeDailyRawFlow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface NodeDailyRawFlowMapper extends BaseMapper<NodeDailyRawFlow> {
    @Insert("INSERT INTO node_daily_raw_flow (node_id, `day`, raw_bytes, updated_time) "
            + "VALUES (#{id}, #{day}, #{bytes}, #{now}) "
            + "ON DUPLICATE KEY UPDATE raw_bytes = raw_bytes + VALUES(raw_bytes), "
            + "updated_time = GREATEST(updated_time, VALUES(updated_time))")
    int addRaw(@Param("id") Long id, @Param("day") String day,
               @Param("bytes") long rawBytes, @Param("now") long now);
}
