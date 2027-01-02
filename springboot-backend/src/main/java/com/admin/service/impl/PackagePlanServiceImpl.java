package com.admin.service.impl;

import com.admin.common.utils.WebSocketServer;

import com.admin.common.dto.PackagePlanDto;
import com.admin.common.dto.PackagePlanUpdateDto;
import com.admin.common.lang.R;
import com.admin.common.utils.JwtUtil;
import com.admin.entity.PackagePlan;
import com.admin.entity.NodeGroup;
import com.admin.mapper.NodeGroupMapper;
import com.admin.entity.RedeemCode;
import com.admin.entity.User;
import com.admin.entity.UserGroup;
import com.admin.mapper.PackagePlanMapper;
import com.admin.mapper.RedeemCodeMapper;
import com.admin.service.ForwardService;
import com.admin.service.PackagePlanService;
import com.admin.service.UserGroupService;
import com.admin.service.UserService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * <p>
 * 套餐服务实现类
 * </p>
 *
 * @author QAQ
 * @since 2026-09-21
 */
@Service
public class PackagePlanServiceImpl extends ServiceImpl<PackagePlanMapper, PackagePlan> implements PackagePlanService {

    private static final String ERROR_PACKAGE_NOT_FOUND = "套餐不存在";
    private static final String ERROR_GROUP_NOT_FOUND = "分配的用户组不存在";
    private static final String ERROR_CREATE_FAILED = "套餐创建失败";
    private static final String ERROR_UPDATE_FAILED = "套餐更新失败";
    private static final String SUCCESS_UPDATE_MSG = "套餐更新成功";
    private static final String SUCCESS_DELETE_MSG = "套餐删除成功";

    @Autowired
    @Lazy
    private UserGroupService userGroupService;

    @Autowired
    @Lazy
    private ForwardService forwardService;

    @Autowired
    @Lazy
    private UserService userService;

    @Autowired
    private RedeemCodeMapper redeemCodeMapper;

    @Autowired
    private NodeGroupMapper nodeGroupMapper;

    private boolean assignNodeGroups(PackagePlan plan, List<Long> selection) {
        if (selection == null) return true;
        List<Long> ids = selection.stream().distinct().collect(Collectors.toList());
        if (ids.stream().anyMatch(id -> id == null || id <= 0)) return false;
        if (!ids.isEmpty() && nodeGroupMapper.selectList(new QueryWrapper<NodeGroup>().select("id")
                .in("id", ids).orderByAsc("id").last("FOR UPDATE")).size() != ids.size()) return false;
        plan.setStoredNodeGroupIds(ids.stream().map(String::valueOf).collect(Collectors.joining(",")));
        return true;
    }

    private boolean assignPlanGroups(PackagePlan plan, List<Long> selected, Long legacyId) {
        if (selected == null) {
            selected = legacyId == null || legacyId.equals(plan.getGroupId())
                    ? plan.getGroupIds() : Collections.singletonList(legacyId);
        }
        List<Long> ids = selected.stream().distinct().collect(Collectors.toList());
        if (ids.isEmpty()) {
            // group_id 为非空列，0 表示套餐不分配用户组。
            plan.setGroupId(0L);
            plan.setAdditionalGroupIds("");
            return true;
        }
        if (ids.stream().anyMatch(id -> id == null || id <= 0)) return false;
        List<UserGroup> groups = userGroupService.list(new QueryWrapper<UserGroup>().select("id")
                .in("id", ids).orderByAsc("id").last("FOR UPDATE"));
        if (groups.size() != ids.size()) return false;
        plan.assignGroups(ids);
        return true;
    }

    @Override
    @Transactional
    public R createPackagePlan(PackagePlanDto packagePlanDto) {
        PackagePlan packagePlan = new PackagePlan();
        if (!assignPlanGroups(packagePlan, packagePlanDto.getGroupIds(), packagePlanDto.getGroupId())) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }
        if (!assignNodeGroups(packagePlan, packagePlanDto.getNodeGroupIds())) return R.err("所选节点组不存在");
        BeanUtils.copyProperties(packagePlanDto, packagePlan, "groupId");
        String typeError = normalizeType(packagePlan);
        if (typeError != null) {
            return R.err(typeError);
        }

        long currentTime = System.currentTimeMillis();
        packagePlan.setCreatedTime(currentTime);
        packagePlan.setUpdatedTime(currentTime);
        packagePlan.setStatus(1);
        if (packagePlan.getHidden() == null) {
            packagePlan.setHidden(0);
        }
        if (packagePlan.getSort() == null) {
            packagePlan.setSort(0);
        }

        boolean result = this.save(packagePlan);
        return result ? R.ok() : R.err(ERROR_CREATE_FAILED);
    }

    @Override
    public R getAllPackagePlans() {
        Integer roleId = JwtUtil.getRoleIdFromToken();
        if (roleId != null && roleId == 0) {
            return R.ok(this.list(new QueryWrapper<PackagePlan>().orderByAsc("sort")));
        }

        // 普通用户（含商城页面）只能看到未隐藏的套餐
        List<PackagePlan> plans = this.list(new QueryWrapper<PackagePlan>().eq("hidden", 0).orderByAsc("sort"));
        return R.ok(plans);
    }

    @Override
    @Transactional
    public R updatePackagePlan(PackagePlanUpdateDto packagePlanUpdateDto) {
        PackagePlan packagePlan = lockPlan(packagePlanUpdateDto.getId());
        if (packagePlan == null) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }

        if (!assignPlanGroups(packagePlan, packagePlanUpdateDto.getGroupIds(), packagePlanUpdateDto.getGroupId())) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }
        List<Integer> oldLimits = planLimits(packagePlan);
        if (!assignNodeGroups(packagePlan, packagePlanUpdateDto.getNodeGroupIds())) return R.err("所选节点组不存在");
        // 旧客户端没有连接限制字段，省略时保留原值，显式传 0 才清除。
        BeanUtils.copyProperties(packagePlanUpdateDto, packagePlan, "groupId", "userIpLimit", "userConnLimit");
        if (packagePlanUpdateDto.getUserIpLimit() != null) packagePlan.setUserIpLimit(packagePlanUpdateDto.getUserIpLimit());
        if (packagePlanUpdateDto.getUserConnLimit() != null) packagePlan.setUserConnLimit(packagePlanUpdateDto.getUserConnLimit());
        String typeError = normalizeType(packagePlan);
        if (typeError != null) {
            return R.err(typeError);
        }
        packagePlan.setUpdatedTime(System.currentTimeMillis());

        boolean result = this.updateById(packagePlan);
        if (result && !oldLimits.equals(planLimits(packagePlan))) {
            List<Integer> userIds = userService.list(new QueryWrapper<User>().eq("package_id", packagePlan.getId()))
                    .stream().map(u -> u.getId().intValue()).collect(Collectors.toList());
            forwardService.refreshLimitsAfterCommit(userIds);
        }
        return result ? R.ok(SUCCESS_UPDATE_MSG) : R.err(ERROR_UPDATE_FAILED);
    }

    private static List<Integer> planLimits(PackagePlan plan) {
        return List.of(plan.getUserSpeedLimit() == null ? 0 : plan.getUserSpeedLimit(),
                plan.getUserIpLimit() == null ? 0 : plan.getUserIpLimit(),
                plan.getUserConnLimit() == null ? 0 : plan.getUserConnLimit());
    }

    @Override
    public PackagePlan lockPlan(Long id) {
        return this.getOne(new QueryWrapper<PackagePlan>().eq("id", id).last("FOR UPDATE"));
    }

    @Override
    @Transactional
    public R deletePackagePlan(Long id) {
        if (lockPlan(id) == null) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }

        return deleteUnusedPlans(Collections.singletonList(id));
    }

    @Override
    @Transactional
    public R batchDeletePackagePlans(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return R.err("请选择要删除的套餐");
        }

        List<Long> existing = this.list(new QueryWrapper<PackagePlan>().in("id", ids)
                        .orderByAsc("id").last("FOR UPDATE"))
                .stream().map(PackagePlan::getId).collect(Collectors.toList());
        return existing.isEmpty() ? R.err(ERROR_PACKAGE_NOT_FOUND) : deleteUnusedPlans(existing);
    }

    private R deleteUnusedPlans(List<Long> ids) {
        if (userService.count(new QueryWrapper<User>().in("package_id", ids)) > 0) {
            return R.err("所选套餐仍有用户使用，请改为隐藏，或先为用户更换套餐");
        }
        long activeCodes = redeemCodeMapper.selectCount(new QueryWrapper<RedeemCode>()
                .in("package_id", ids).gt("uses_remaining", 0));
        if (activeCodes > 0) {
            return R.err("所选套餐仍有 " + activeCodes + " 个可用兑换码，请先处理兑换码或隐藏套餐");
        }
        boolean result = this.removeByIds(ids);
        return result ? R.ok(SUCCESS_DELETE_MSG) : R.err("套餐删除失败");
    }

    @Override
    public R reorderPackagePlans(List<Map<String, Object>> plans) {
        if (plans == null || plans.isEmpty()) {
            return R.err("排序数据不能为空");
        }

        List<PackagePlan> toUpdate = new java.util.ArrayList<>();
        for (Map<String, Object> item : plans) {
            PackagePlan plan = new PackagePlan();
            plan.setId(Long.valueOf(item.get("id").toString()));
            plan.setSort(Integer.valueOf(item.get("sort").toString()));
            toUpdate.add(plan);
        }

        boolean result = this.updateBatchById(toUpdate);
        return result ? R.ok("排序更新成功") : R.err("排序更新失败");
    }

    /** 与购买套餐一致：流量或规则数为 0 表示不限，写成 99999 */
    private static final long UNLIMITED_QUOTA = 99999L;

    @Override
    @Transactional
    public R pushPackagePlanToUsers(Long id, boolean flow, boolean group, boolean rules, boolean limits) {
        PackagePlan plan = id == null ? null : this.getById(id);
        if (plan == null) {
            return R.err(ERROR_PACKAGE_NOT_FOUND);
        }
        if (!flow && !group && !rules && !limits) {
            return R.err("请选择要推送的内容");
        }
        if (PackagePlan.TYPE_TRAFFIC_STACK.equals(plan.effectiveType())) {
            return R.err("可叠加流量包不作为用户的套餐，没有可推送的用户");
        }
        group = group && !plan.getGroupIds().isEmpty();
        if (!flow && !group && !rules && !limits) return R.ok(0);
        if (group && plan.getGroupIds().stream().anyMatch(groupId -> userGroupService.getById(groupId) == null)) {
            return R.err(ERROR_GROUP_NOT_FOUND);
        }

        List<Integer> userIds = userService.list(new QueryWrapper<User>().select("id").eq("package_id", plan.getId()))
                .stream().map(u -> u.getId().intValue()).collect(Collectors.toList());
        if (userIds.isEmpty()) {
            return R.ok(0);
        }

        int affected = userIds.size();
        if (flow || group || rules) {
            UpdateWrapper<User> wrapper = new UpdateWrapper<User>().eq("package_id", plan.getId()).in("id", userIds);
            if (flow) {
                wrapper.set("flow", plan.getTraffic() == null || plan.getTraffic().signum() <= 0
                        ? BigDecimal.valueOf(UNLIMITED_QUOTA) : plan.getTraffic());
            }
            if (group) {
                wrapper.set("group_id", plan.getGroupId()).set("additional_group_ids", plan.getAdditionalGroupIds());
            }
            if (rules) {
                wrapper.set("num", plan.getMaxRules() == null || plan.getMaxRules() <= 0 ? UNLIMITED_QUOTA : plan.getMaxRules());
            }
            wrapper.set("updated_time", System.currentTimeMillis());
            affected = userService.getBaseMapper().update(null, wrapper);
            if (affected == 0) {
                return R.err("套餐推送失败，未更新任何用户");
            }
        }
        if (limits) {
            forwardService.refreshLimitsAfterCommit(userIds);
        }
        if (group) {
            WebSocketServer.broadcastProbeVisibilityAfterCommit();
        }
        // 返回推送到的用户数，前端据此提示
        return R.ok(affected);
    }

    /**
     * 校验并规范套餐类型和时长倍数：未传类型时按旧规则推断（有效天数大于 0 为日付，否则为不限时流量包）；
     * 月付 / 日付 / 周付 / 半年付 / 一年付的时长倍数至少为 1；不限时流量包不使用时长倍数，统一存 0；可叠加流量包必须有流量
     *
     * @return 校验失败的提示，通过时返回 null
     */
    private String normalizeType(PackagePlan plan) {
        if (plan.getType() == null || plan.getType().trim().isEmpty() || "normal".equals(plan.getType())) {
            plan.setType(plan.effectiveType());
        }
        String type = plan.getType().trim();
        if (!PackagePlan.TYPES.contains(type)) {
            return "套餐类型不合法";
        }
        plan.setType(type);
        if (PackagePlan.DURATION_TYPES.contains(type)) {
            if (plan.getDurationDays() == null || plan.getDurationDays() < 1) {
                return "时长倍数至少为 1";
            }
        } else {
            plan.setDurationDays(0);
        }
        if (PackagePlan.TYPE_TRAFFIC_STACK.equals(type) && (plan.getTraffic() == null || plan.getTraffic().signum() <= 0)) {
            return "可叠加流量包的流量必须大于 0";
        }
        return null;
    }
}
