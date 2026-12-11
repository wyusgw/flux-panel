package com.admin.service.impl;

import com.admin.common.dto.NodeGroupDto;
import com.admin.common.dto.NodeGroupUpdateDto;
import com.admin.common.lang.R;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.Node;
import com.admin.entity.NodeGroup;
import com.admin.entity.NodeGroupRelation;
import com.admin.mapper.NodeMapper;
import com.admin.mapper.PackagePlanMapper;
import com.admin.entity.PackagePlan;
import com.admin.mapper.NodeGroupMapper;
import com.admin.mapper.NodeGroupRelationMapper;
import com.admin.service.NodeGroupService;
import com.admin.service.NodeService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * 节点组服务实现类
 * </p>
 *
 * @author QAQ
 * @since 2026-09-27
 */
@Service
public class NodeGroupServiceImpl extends ServiceImpl<NodeGroupMapper, NodeGroup> implements NodeGroupService {

    private static final String ERROR_GROUP_NOT_FOUND = "节点组不存在";
    private static final String ERROR_CREATE_FAILED = "节点组创建失败";
    private static final String ERROR_UPDATE_FAILED = "节点组更新失败";
    private static final String SUCCESS_UPDATE_MSG = "节点组更新成功";
    private static final String SUCCESS_DELETE_MSG = "节点组删除成功";

    @Resource
    private NodeGroupRelationMapper nodeGroupRelationMapper;

    @Resource
    private NodeMapper nodeMapper;

    @Resource
    private PackagePlanMapper packagePlanMapper;

    @Resource
    private NodeService nodeService;

    @Override
    @Transactional
    public R createNodeGroup(NodeGroupDto nodeGroupDto) {
        NodeGroup nodeGroup = new NodeGroup();
        BeanUtils.copyProperties(nodeGroupDto, nodeGroup);

        // 自定义 ID：必须是正数且没被占用，不传则由数据库自动生成
        if (nodeGroup.getId() != null) {
            if (nodeGroup.getId() <= 0) {
                return R.err("节点组 ID 必须大于 0");
            }
            if (this.getById(nodeGroup.getId()) != null) {
                return R.err("节点组 ID 已存在");
            }
        }

        long currentTime = System.currentTimeMillis();
        nodeGroup.setCreatedTime(currentTime);
        nodeGroup.setUpdatedTime(currentTime);
        nodeGroup.setStatus(1);
        if (nodeGroup.getSort() == null) {
            nodeGroup.setSort(0);
        }

        List<Long> members = nodeGroupDto.getNodeIds();
        if (!validNodes(members)) return R.err("所选节点不存在");
        boolean result = nodeGroup.getId() != null ? baseMapper.insertWithId(nodeGroup) > 0 : this.save(nodeGroup);
        if (!result) return R.err(ERROR_CREATE_FAILED);
        replaceMembers(nodeGroup.getId(), members);
        notifyProbe();
        return R.ok();
    }

    @Override
    public R getAllNodeGroups() {
        return listGroups(new QueryWrapper<NodeGroupRelation>(), false);
    }

    @Override
    public R listProbeGroups() {
        QueryWrapper<NodeGroupRelation> relations = new QueryWrapper<>();
        if (!Integer.valueOf(0).equals(JwtUtil.getRoleIdFromToken())) {
            Set<Long> visible = nodeService.getVisibleNodeIds(JwtUtil.getUserIdFromToken());
            if (visible.isEmpty()) return R.ok(Collections.emptyList());
            relations.in("node_id", visible);
        }
        return listGroups(relations, true);
    }

    private R listGroups(QueryWrapper<NodeGroupRelation> relations, boolean onlyWithMembers) {

        Map<Long, List<Long>> members = nodeGroupRelationMapper.selectList(relations.orderByAsc("node_id"))
                .stream().collect(Collectors.groupingBy(NodeGroupRelation::getNodeGroupId,
                        Collectors.mapping(NodeGroupRelation::getNodeId, Collectors.toList())));
        if (onlyWithMembers && members.isEmpty()) return R.ok(Collections.emptyList());
        List<NodeGroup> groups = this.list(new QueryWrapper<NodeGroup>()
                .in(onlyWithMembers, "id", members.keySet()).orderByAsc("sort", "id"));
        List<Map<String, Object>> result = groups.stream().map(group -> {
            Map<String, Object> item = new HashMap<>();
            item.put("id", group.getId());
            item.put("name", group.getName());
            item.put("sort", group.getSort());
            List<Long> ids = members.getOrDefault(group.getId(), Collections.emptyList());
            item.put("nodeCount", ids.size());
            item.put("nodeIds", ids);
            return item;
        }).collect(Collectors.toList());

        return R.ok(result);
    }

    @Override
    public R listNodes() {
        return R.ok(nodeMapper.selectMaps(new QueryWrapper<Node>().select("id", "name").orderByAsc("id")));
    }

    private boolean validNodes(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return true;
        List<Long> distinct = ids.stream().distinct().sorted().collect(Collectors.toList());
        return nodeMapper.selectList(new QueryWrapper<Node>().select("id").in("id", distinct)
                .orderByAsc("id").last("FOR UPDATE")).size() == distinct.size();
    }

    private void notifyProbe() {
        WebSocketServer.broadcastAfterCommit("{\"type\":\"nodeGroupsChanged\"}");
    }

    private void replaceMembers(Long groupId, List<Long> ids) {
        if (ids == null) return;
        nodeGroupRelationMapper.delete(new QueryWrapper<NodeGroupRelation>().eq("node_group_id", groupId));
        for (Long nodeId : ids.stream().distinct().collect(Collectors.toList())) {
            NodeGroupRelation relation = new NodeGroupRelation();
            relation.setNodeGroupId(groupId);
            relation.setNodeId(nodeId);
            relation.setCreatedTime(System.currentTimeMillis());
            nodeGroupRelationMapper.insert(relation);
        }
    }

    @Override
    @Transactional
    public R updateNodeGroup(NodeGroupUpdateDto nodeGroupUpdateDto) {
        NodeGroup nodeGroup = this.getOne(new QueryWrapper<NodeGroup>().eq("id", nodeGroupUpdateDto.getId()).last("FOR UPDATE"));
        if (nodeGroup == null) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }

        if (!validNodes(nodeGroupUpdateDto.getNodeIds())) return R.err("所选节点不存在");
        nodeGroup.setName(nodeGroupUpdateDto.getName());
        nodeGroup.setUpdatedTime(System.currentTimeMillis());

        boolean result = this.updateById(nodeGroup);
        if (!result) return R.err(ERROR_UPDATE_FAILED);
        replaceMembers(nodeGroup.getId(), nodeGroupUpdateDto.getNodeIds());
        notifyProbe();
        return R.ok(SUCCESS_UPDATE_MSG);
    }

    @Override
    @Transactional
    public R deleteNodeGroup(Long id) {
        return batchDeleteNodeGroup(Collections.singletonList(id));
    }

    @Override
    @Transactional
    public R batchDeleteNodeGroup(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return R.err("请选择要删除的节点组");
        }

        if (list(new QueryWrapper<NodeGroup>().select("id").in("id", ids)
                .orderByAsc("id").last("FOR UPDATE")).isEmpty()) return R.err(ERROR_GROUP_NOT_FOUND);
        QueryWrapper<PackagePlan> linkedPlans = new QueryWrapper<>();
        for (Long id : ids) {
            linkedPlans.or().apply("CONCAT(',', node_group_ids, ',') LIKE {0}", "%," + id + ",%");
        }
        if (packagePlanMapper.selectCount(linkedPlans) > 0) return R.err("节点组仍有关联的套餐，请先解除关联");

        boolean result = this.removeByIds(ids);
        if (result) {
            removeMemberships(ids);
        }
        return result ? R.ok(SUCCESS_DELETE_MSG) : R.err("节点组删除失败");
    }

    private void removeMemberships(List<Long> ids) {
        nodeGroupRelationMapper.delete(new QueryWrapper<NodeGroupRelation>().in("node_group_id", ids));
        notifyProbe();
    }

    @Override
    public R reorderNodeGroups(List<Map<String, Object>> groups) {
        if (groups == null || groups.isEmpty()) {
            return R.err("排序数据不能为空");
        }

        List<NodeGroup> toUpdate = new java.util.ArrayList<>();
        for (Map<String, Object> item : groups) {
            NodeGroup nodeGroup = new NodeGroup();
            nodeGroup.setId(Long.valueOf(item.get("id").toString()));
            nodeGroup.setSort(Integer.valueOf(item.get("sort").toString()));
            toUpdate.add(nodeGroup);
        }

        boolean result = this.updateBatchById(toUpdate);
        if (result) notifyProbe();
        return result ? R.ok("排序更新成功") : R.err("排序更新失败");
    }
}
