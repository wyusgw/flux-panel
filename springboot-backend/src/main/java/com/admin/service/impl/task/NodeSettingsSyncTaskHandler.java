package com.admin.service.impl.task;

import com.admin.common.dto.FluxNodeDto;
import com.admin.common.dto.NodeSettingsSnapshot;
import com.admin.common.lang.R;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.Node;
import com.admin.entity.TaskQueue;
import com.admin.service.NodeService;
import com.admin.service.TaskHandler;
import com.admin.service.TaskQueueService;
import com.admin.service.impl.NodeServiceImpl;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.List;
import java.util.Objects;

@Component
public class NodeSettingsSyncTaskHandler implements TaskHandler {
    public static final String TASK_TYPE = "NODE_SETTINGS_SYNC";

    @Resource
    @Lazy
    private NodeService nodeService;

    @Resource
    @Lazy
    private TaskQueueService taskQueueService;

    public void queueUpdatedSettings(Long nodeId) {
        taskQueueService.removeByTypeAndKey(getTaskType(), nodeId.toString());
        queue(nodeId);
    }

    public void queue(Long nodeId) {
        enqueue(nodeId, null);
    }

    public void queueRestore(Long nodeId, boolean restoreProxy) {
        TaskQueue previous = taskQueueService.getOne(new QueryWrapper<TaskQueue>().eq("task_type", TASK_TYPE)
                .eq("dedup_key", nodeId.toString()).eq("status", "PENDING"));
        if (previous != null && previous.getPayload() != null) {
            restoreProxy |= JSONObject.parseObject(previous.getPayload()).getBooleanValue("restoreLegacyProxy");
        }
        taskQueueService.removeByTypeAndKey(TASK_TYPE, nodeId.toString());
        enqueue(nodeId, restoreProxy);
    }

    private void enqueue(Long nodeId, Boolean restoreLegacyProxy) {
        JSONObject payload = new JSONObject();
        payload.put("nodeId", nodeId);
        payload.put("summary", "同步节点 #" + nodeId + " 的协议屏蔽和代理设置");
        if (restoreLegacyProxy != null) {
            payload.put("restoreLegacyProxy", restoreLegacyProxy);
        }
        Long taskId = taskQueueService.enqueue(getTaskType(), nodeId.toString(), payload.toJSONString(), List.of(nodeId), null);
        if (taskId == null) {
            throw new IllegalStateException("无法登记节点 " + nodeId + " 的设置同步任务");
        }
        taskQueueService.dispatch(taskId);
    }

    @Override
    public String getTaskType() {
        return TASK_TYPE;
    }

    @Override
    public String getLabel() {
        return "节点设置同步";
    }

    @Override
    @Transactional
    public R handle(TaskQueue task) {
        JSONObject payload = JSONObject.parseObject(task.getPayload());
        Long nodeId = payload == null ? null : payload.getLong("nodeId");
        if (nodeId == null) {
            return R.err("任务缺少节点 ID");
        }
        Node node = nodeService.getById(nodeId);
        if (node == null) {
            return R.ok();
        }
        if (NodeServiceImpl.supportsSettingsRevision(node.getVersion())) {
            return WebSocketServer.pushNodeSettings(nodeId, NodeSettingsSnapshot.from(node));
        }
        if (!payload.containsKey("restoreLegacyProxy")) {
            return R.err("节点版本不支持带修订号的设置同步");
        }
        // Legacy commands have no revision on the wire. Serialize them with panel edits to this node.
        node = nodeService.getOne(new QueryWrapper<Node>().eq("id", nodeId).last("FOR UPDATE"));
        if (node == null) {
            return R.ok();
        }
        NodeSettingsSnapshot desired = NodeSettingsSnapshot.from(node);
        if (NodeServiceImpl.supportsSettingsRevision(node.getVersion())) {
            return WebSocketServer.pushNodeSettings(nodeId, desired);
        }
        JSONObject protocol = desired.commandPayload();
        protocol.remove("revision");
        protocol.remove("proxy");
        FluxNodeDto reply = WebSocketServer.send_msg(nodeId, protocol, "SetProtocol", 10);
        if ("OK".equals(reply.getMsg()) && payload.getBooleanValue("restoreLegacyProxy")) {
            JSONObject proxy = new JSONObject();
            proxy.put("proxy", desired.proxy());
            reply = WebSocketServer.send_msg(nodeId, proxy, "SetProxy", 15);
        }
        return "OK".equals(reply.getMsg()) ? R.ok() : R.err(Objects.toString(reply.getMsg(), "节点未确认恢复设置"));
    }
}
