package com.admin.mapper;

import com.admin.entity.StatisticsFlow;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * <p>
 *  Mapper 接口
 * </p>
 *
 * @author QAQ
 * @since 2025-08-14
 */
public interface StatisticsFlowMapper extends BaseMapper<StatisticsFlow> {

    @Insert("INSERT INTO hourly_billed_flow (user_id, bucket_start, time, flow, total_flow) "
            + "SELECT id, #{bucketStart}, #{hour}, #{bytes}, COALESCE(in_flow, 0) + COALESCE(out_flow, 0) "
            + "FROM `user` WHERE id = #{userId} "
            + "ON DUPLICATE KEY UPDATE flow = hourly_billed_flow.flow + VALUES(flow), total_flow = VALUES(total_flow)")
    int addHourlyFlow(@Param("userId") Integer userId, @Param("bucketStart") long bucketStart,
                      @Param("hour") String hour, @Param("bytes") long bytes);

    @Select("SELECT user_id, bucket_start AS created_time, time, flow, total_flow FROM hourly_billed_flow "
            + "WHERE user_id = #{userId} AND bucket_start >= #{start} AND bucket_start < #{end}")
    List<StatisticsFlow> listHourlyFlow(@Param("userId") Long userId, @Param("start") long start, @Param("end") long end);

    @Delete("DELETE FROM hourly_billed_flow WHERE bucket_start < #{cutoff}")
    int pruneHourlyFlow(@Param("cutoff") long cutoff);

    @Delete("DELETE FROM hourly_billed_flow WHERE user_id = #{userId}")
    int deleteHourlyFlow(@Param("userId") Long userId);

}
