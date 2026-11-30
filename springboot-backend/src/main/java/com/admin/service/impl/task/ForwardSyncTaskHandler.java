package com.admin.service.impl.task;

import com.admin.common.lang.R;
import com.admin.service.ForwardService;
import com.admin.service.TaskHandler;
import com.admin.entity.Forward;
import com.admin.entity.TaskQueue;
import com.admin.entity.Tunnel;
import com.alibaba.fastjson.JSONObject;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

/**
 * <p>
 * 任务队列的「转发同步」处理器：转发规则因目标节点离线导致 gost 配置推送失败时登记的任务，
 * 由此处理器负责重试推送或暂停。payload 可包含触发暂停的上报服务名。
 * </p>
 *
 * @author QAQ
 * @since 2026-09-24
 */
@Component
public class ForwardSyncTaskHandler implements TaskHandler {

    public static final String INGRESS_CLEANUP_PREFIX = "ingress-cleanup:";
    public static final String DEPLOYMENT_RECOVERY_PREFIX = "deployment:";
    public static final String LEGACY_DEVICE_PREFIX = "legacy-device:";

    @Resource
    @Lazy
    private ForwardService forwardService;

    @Override
    public String getTaskType() {
        return "FORWARD_SYNC";
    }

    @Override
    public String getLabel() {
        return "转发同步";
    }

    @Override
    public R handle(TaskQueue task) {
        JSONObject payload = JSONObject.parseObject(task.getPayload());
        Long ingressGroupId = payload == null ? null : payload.getLong("ingressPolicyGroupId");
        if (ingressGroupId != null) {
            Integer mode = payload.getInteger("directMode");
            return mode == null ? R.err("任务数据缺少入口策略")
                    : forwardService.retryIngressPolicySync(ingressGroupId, mode, payload.getLong("demoUserId"));
        }
        Long deviceConfigGroupId = payload == null ? null : payload.getLong("deviceConfigGroupId");
        if (deviceConfigGroupId != null) {
            var exitGroups = payload.getJSONArray("exitGroupIds");
            return exitGroups == null ? R.err("任务数据缺少出口设备组")
                    : forwardService.retryDeviceGroupSync(deviceConfigGroupId, payload.getBooleanValue("refreshEntry"),
                            exitGroups.toJavaList(Long.class), payload.getLong("demoUserId"));
        }
        Long userScopeGroupId = payload == null ? null : payload.getLong("userScopeGroupId");
        if (userScopeGroupId != null) {
            return forwardService.retryUserGroupScopeSync(userScopeGroupId, payload.getLong("demoUserId"));
        }
        Long scopeUserId = payload == null ? null : payload.getLong("scopeUserId");
        Long scopeNodeId = payload == null ? null : payload.getLong("scopeNodeId");
        if (scopeUserId != null || scopeNodeId != null) {
            return forwardService.retryScopeSync(null, scopeUserId, scopeNodeId, payload.getLong("demoUserId"));
        }
        Long forwardId = payload != null ? payload.getLong("forwardId") : null;
        if (forwardId == null) {
            return R.err("任务数据缺少 forwardId");
        }
        if (payload.getBooleanValue("syncLegacyDevice")) {
            return forwardService.retryLegacyDeviceSync(forwardId);
        }
        if (payload.containsKey("cleanupIngressTunnel")) {
            Tunnel oldTunnel = payload.getObject("cleanupIngressTunnel", Tunnel.class);
            String serviceName = payload.getString("cleanupServiceName");
            if (oldTunnel == null || serviceName == null) {
                return R.err("旧出口清理任务数据不完整");
            }
            return payload.getBooleanValue("cleanupEntry")
                    ? forwardService.cleanRetiredForwardPath(forwardId, oldTunnel, serviceName, true)
                    : forwardService.cleanPreviousIngressPath(forwardId, oldTunnel, serviceName);
        }
        if (payload.containsKey("previousForward")) {
            Forward previous = payload.getObject("previousForward", Forward.class);
            Forward attempted = payload.getObject("attemptedForward", Forward.class);
            Tunnel tunnel = payload.getObject("attemptedTunnel", Tunnel.class);
            if (previous == null || attempted == null || tunnel == null || !forwardId.equals(previous.getId())
                    || !forwardId.equals(attempted.getId())) {
                return R.err("转发路径恢复任务数据不完整");
            }
            return forwardService.recoverForwardDeployment(previous, attempted, tunnel, payload.getInteger("attemptedGrantId"),
                    payload.getBooleanValue("ingressDirect"));
        }
        String reportedServiceName = payload.getString("reportedServiceName");
        return reportedServiceName == null ? forwardService.retrySyncForward(forwardId)
                : forwardService.retrySyncForward(forwardId, reportedServiceName);
    }
}
