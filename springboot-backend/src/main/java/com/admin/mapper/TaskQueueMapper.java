package com.admin.mapper;

import com.admin.entity.TaskQueue;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface TaskQueueMapper extends BaseMapper<TaskQueue> {

    @Select("SELECT q.payload FROM task_queue_node n JOIN task_queue q ON q.id = n.task_queue_id "
            + "WHERE n.node_id = #{nodeId} AND q.task_type = 'FORWARD_SYNC' AND q.status = 'PENDING' "
            + "AND q.dedup_key LIKE CONCAT(#{prefix}, '%')")
    List<String> pendingForwardPayloads(@Param("nodeId") Long nodeId, @Param("prefix") String prefix);
}
