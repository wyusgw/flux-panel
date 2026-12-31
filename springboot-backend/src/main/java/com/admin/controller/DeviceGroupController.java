package com.admin.controller;

import com.admin.common.aop.LogAnnotation;
import com.admin.common.annotation.RequireRole;
import com.admin.common.dto.DeviceGroupDto;
import com.admin.common.dto.DeviceGroupUpdateDto;
import com.admin.common.lang.R;
import com.admin.common.utils.NodeProbeView;
import com.admin.service.DeviceGroupService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * <p>
 * 设备组前端控制器
 * </p>
 *
 * @author QAQ
 * @since 2026-09-21
 */
@RestController
@RequestMapping("/api/v1/deviceGroup")
@CrossOrigin
public class DeviceGroupController extends BaseController {

    @Autowired
    private DeviceGroupService deviceGroupService;

    @LogAnnotation
    @RequireRole
    @PostMapping("/create")
    public R create(@Validated @RequestBody DeviceGroupDto deviceGroupDto) {
        return deviceGroupDto.getNode() == null ? deviceGroupService.createDeviceGroup(deviceGroupDto)
                : R.err("请通过设备与设备组联合保存接口提交节点配置");
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/createWithNode")
    public R createWithNode(@Validated @RequestBody DeviceGroupDto deviceGroupDto) {
        return deviceGroupDto.getNode() != null ? deviceGroupService.createDeviceGroup(deviceGroupDto)
                : R.err("节点配置不能为空");
    }

    @LogAnnotation
    @PostMapping("/list")
    public R list(@RequestParam(name = "probe", defaultValue = "false") boolean probe,
                  @RequestParam(name = "withFlow", defaultValue = "false") boolean withFlow) {
        // 管理员与普通用户均可访问，返回内容按角色区分（用于转发规则的入口/出口选择）
        R result = deviceGroupService.getAllDeviceGroups(withFlow && !probe);
        return probe ? NodeProbeView.groups(result) : result;
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/update")
    public R update(@Validated @RequestBody DeviceGroupUpdateDto deviceGroupUpdateDto) {
        return deviceGroupUpdateDto.getNode() == null ? deviceGroupService.updateDeviceGroup(deviceGroupUpdateDto)
                : R.err("请通过设备与设备组联合保存接口提交节点配置");
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/updateWithNode")
    public R updateWithNode(@Validated @RequestBody DeviceGroupUpdateDto deviceGroupUpdateDto) {
        return deviceGroupUpdateDto.getNode() != null ? deviceGroupService.updateDeviceGroup(deviceGroupUpdateDto)
                : R.err("节点配置不能为空");
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/delete")
    public R delete(@RequestBody Map<String, Object> params) {
        Long id = Long.valueOf(params.get("id").toString());
        return deviceGroupService.deleteDeviceGroup(id);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/batchDelete")
    public R batchDelete(@RequestBody Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        List<Object> rawIds = (List<Object>) params.get("ids");
        List<Long> ids = rawIds == null ? null : rawIds.stream().map(id -> Long.valueOf(id.toString())).collect(java.util.stream.Collectors.toList());
        return deviceGroupService.batchDeleteDeviceGroup(ids);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/clearFlow")
    public R clearFlow(@RequestBody Map<String, Object> params) {
        if (!(params.get("ids") instanceof List<?> ids)
                || ids.stream().anyMatch(id -> !(id instanceof Integer || id instanceof Long))) {
            return R.err(400, "请选择要清空流量的设备");
        }
        return deviceGroupService.clearDeviceGroupFlow(ids.stream().map(id -> ((Number) id).longValue()).toList());
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/reorder")
    public R reorder(@RequestBody Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) params.get("groups");
        return deviceGroupService.reorderDeviceGroups(groups);
    }

    /**
     * 保存推送通知页「设备组覆盖设置」表格：批量更新各设备组的离线宽限期/保留期覆盖配置
     */
    @LogAnnotation
    @RequireRole
    @PostMapping("/offlineConfig")
    public R updateOfflineConfig(@RequestBody Map<String, Object> params) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> groups = (List<Map<String, Object>>) params.get("groups");
        return deviceGroupService.updateOfflineConfig(groups);
    }
}
