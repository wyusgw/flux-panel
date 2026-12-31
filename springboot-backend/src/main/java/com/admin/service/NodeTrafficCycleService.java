package com.admin.service;

import com.admin.entity.NodeTrafficCycle;
import com.baomidou.mybatisplus.extension.service.IService;

import java.time.LocalTime;
import java.util.Map;
import java.util.Set;

public interface NodeTrafficCycleService extends IService<NodeTrafficCycle> {

    /**
     * 节点每次上报系统信息时调用：用网卡累计值（rawUp/rawDown）更新该节点的周期流量，返回更新后的周期数据（只读快照）。
     * 周期到了重置日会自动清零重新累计；网卡计数器变小（服务器重启）时把新值整体计为增量。
     */
    NodeTrafficCycle record(Long nodeId, long rawUp, long rawDown);

    /**
     * @param bootTime 节点上报的开机时间（Unix 秒），旧版节点没有时传 null
     */
    NodeTrafficCycle record(Long nodeId, long rawUp, long rawDown, Long bootTime);

    /** 节点当前周期已用的上传加下载字节数，还没有记录或已进入新周期时为 0 */
    long usedBytes(Long nodeId);

    /** 按同一个周期起点批量读取节点流量，含尚未落库的增量。 */
    Map<Long, Long> usedBytesByNode(Set<Long> nodeIds);

    /** 清零节点当前周期的累计流量，落库成功后返回 true；没有上报记录时已是零。 */
    boolean clear(Long nodeId);

    /** 当前配置的每月重置日（站点设置 node_traffic_reset_day），默认 1，范围 1-31 */
    int getResetDay();

    /** 当前配置的重置时刻（站点设置 node_traffic_reset_time，格式 HH:mm），默认 00:00 */
    LocalTime getResetTime();

    /** 把内存中的最新周期流量落库（定时任务与停机时调用） */
    void flush();
}
