package com.admin.service;

import com.admin.common.dto.ForwardDto;
import com.admin.common.dto.ForwardUpdateDto;
import com.admin.common.lang.R;
import com.admin.entity.Forward;
import com.admin.entity.Tunnel;
import com.admin.entity.UserTunnel;
import com.baomidou.mybatisplus.extension.service.IService;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
public interface ForwardService extends IService<Forward> {

    /**
     * 创建端口转发
     * @param forwardDto 转发数据
     * @return 结果
     */
    R createForward(ForwardDto forwardDto);

    R checkCreateAccess(Integer userId);

    /**
     * 获取端口转发列表
     * @return 结果
     */
    R getAllForwards();

    /**
     * 更新端口转发
     * @param forwardUpdateDto 更新数据
     * @return 结果
     */
    R updateForward(ForwardUpdateDto forwardUpdateDto);

    /** 隧道配置变化或上次同步未完成时，推送该规则当前配置。 */
    R syncForwardForTunnel(Long forwardId, Integer tunnelId, boolean configurationChanged);

    /** 返回本次上线已派送的队列项 ID，供节点重试流程去重。 */
    Set<Long> queueOnlineNodeForwards(Long nodeId);

    R runTunnelUpdate(java.util.function.Supplier<R> update);

    R migrateTunnelForward(Forward forward, Tunnel previous, Tunnel updated);

    void queueTunnelForwardSync(Forward forward, Tunnel tunnel);

    boolean queueIngressPolicySync(Long groupId, Long entryNodeId, int directMode, boolean policyChanged, Long demoUserId);

    R retryIngressPolicySync(Long groupId, int directMode, Long demoUserId);

    void queueDeviceGroupSync(Long groupId, boolean refreshEntry, Set<Long> exitGroups, Long demoUserId);

    R retryDeviceGroupSync(Long groupId, boolean refreshEntry, List<Long> exitGroups, Long demoUserId);

    void queueLegacyDeviceSync();

    R retryLegacyDeviceSync(Long forwardId);

    void queueUserGroupScopeSync(Long groupId, Long demoUserId);

    R retryUserGroupScopeSync(Long groupId, Long demoUserId);

    void queueUserScopeSync(Long userId, Long demoUserId);

    void queueNodeScopeSync(Long nodeId, Long demoUserId);

    R retryScopeSync(Long groupId, Long userId, Long nodeId, Long demoUserId);

    R cleanPreviousIngressPath(Long forwardId, Tunnel oldTunnel, String serviceName);

    R cleanRetiredForwardPath(Long forwardId, Tunnel oldTunnel, String serviceName, boolean cleanEntry);

    void queueRestoredRouteCleanup(Long forwardId);

    R cleanReportedRelay(Long nodeId, Long forwardId, String serviceName);

    R syncRestoredForward(Long forwardId);

    /** 下发使用该出口地址的运行中规则，失败时保留队列重试。 */
    void syncForNodeAddressChange(Long nodeId, List<Long> tunnelIds);

    /**
     * 删除端口转发
     * @param id 转发ID
     * @return 结果
     */
    R deleteForward(Long id);

    /** 清理被撤销授权的部署，并在节点确认删除后移除规则。 */
    R deleteForwardsForGrant(UserTunnel grant);

    /** 清理被停用账号的转发，运行配置和规则记录均删除后才返回成功。 */
    R deleteForwardsForUser(Long userId);

    /**
     * 强制删除端口转发
     * 跳过GOST节点验证，直接删除数据库记录
     * @param id 转发ID
     * @return 结果
     */
    R forceDeleteForward(Long id);

    /**
     * 清空转发规则自己的已用流量统计（入站 / 出站流量归零），不影响账号的流量额度。
     * 普通用户只能清空自己的规则，有一条不存在或无权限时整批不清
     */
    R clearForwardFlow(List<Long> ids);

    /**
     * 暂停转发服务
     * @param id 转发ID
     * @return 结果
     */
    R pauseForward(Long id);

    /** 暂停被停用、到期或用尽流量的规则，节点失联时登记重试。 */
    R pauseForwardForPolicy(Long id, String reportedServiceName);

    /** 暂停规则前锁定并复查账号额度，或由 grantId 指定的隧道权限额度。 */
    R pauseForwardForExhaustedQuota(Long id, Integer userId, Integer grantId, String reportedServiceName);

    void pauseExpiredForwards(Long id, Long expectedExpiry, boolean tunnelGrant);

    /**
     * 恢复转发服务
     * @param id 转发ID
     * @return 结果
     */
    R resumeForward(Long id);

    /**
     * 转发诊断功能
     * @param id 转发ID
     * @return 诊断结果
     */
    R diagnoseForward(Long id);

    R diagnoseForward(Long id, Integer probeIndex);

    /** 诊断详情：只对某一段重新测试，按「诊断详情连接次数」执行 */
    default R diagnoseForwardDetail(Long id, String leg, String targetIp, Integer targetPort) {
        return diagnoseForwardDetail(id, leg, targetIp, targetPort, null);
    }

    R diagnoseForwardDetail(Long id, String leg, String targetIp, Integer targetPort, Long nodeId);

    /**
     * 更新转发排序
     * @param params 包含forwards数组的参数
     * @return 更新结果
     */
    R updateForwardOrder(Map<String, Object> params);


    void updateForwardA(Forward forward);

    /**
     * 用户的套餐变化（换套餐、套餐限速被修改）后，把这些用户名下正在运行的转发规则的限速重新下发到入口节点，
     * 让新的套餐限速立刻生效，不必逐条规则手动保存。
     * 在事务提交之后异步执行，节点同步失败时登记重试，已经暂停的规则在恢复时使用最新限速。
     */
    void refreshLimitsAfterCommit(java.util.Collection<Integer> userIds);

    /**
     * 重新推送一条转发规则的 gost 配置（用于节点离线补推队列的重试）。
     * 与 {@link #updateForwardA} 不同的是这里会返回推送结果，供队列判断是否重试成功。
     * @param forwardId 转发ID
     * @return 结果（code=0 表示推送成功）
     */
    com.admin.common.dto.GostDto pauseStrayReportedService(Long nodeId, String serviceName);

    boolean hasPendingDeploymentEntry(Long forwardId, Long entryNodeId);

    R recoverForwardDeployment(Forward previous, Forward attempted, Tunnel attemptedTunnel, Integer attemptedGrantId,
                               boolean ingressDirect);

    R retrySyncForward(Long forwardId);

    /** 在重试暂停时也检查触发流量上报的旧服务名。 */
    R retrySyncForward(Long forwardId, String reportedServiceName);
}
