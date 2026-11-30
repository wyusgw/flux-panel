package com.admin.service.impl;

import com.admin.entity.NodeDailyRawFlow;
import com.admin.mapper.NodeDailyRawFlowMapper;
import com.admin.service.NodeDailyRawFlowService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Service
public class NodeDailyRawFlowServiceImpl extends ServiceImpl<NodeDailyRawFlowMapper, NodeDailyRawFlow> implements NodeDailyRawFlowService {

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Override
    public void recordRaw(Long nodeId, long rawBytes) {
        recordRaw(nodeId, LocalDate.now().format(DAY_FORMAT), rawBytes);
    }

    @Override
    public void recordRaw(Long nodeId, String day, long rawBytes) {
        if (nodeId == null || day == null || rawBytes <= 0) return;
        if (baseMapper.addRaw(nodeId, day, rawBytes, System.currentTimeMillis()) < 1) {
            throw new IllegalStateException("节点流量统计写入失败");
        }
    }

    @Override
    public List<NodeDailyRawFlow> listByDay(String day) {
        return this.list(new QueryWrapper<NodeDailyRawFlow>().eq("day", day));
    }
}
