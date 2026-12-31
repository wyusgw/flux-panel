package com.admin.service;

import com.admin.common.dto.DeviceGroupDto;
import com.admin.common.dto.DeviceGroupUpdateDto;
import com.admin.common.dto.UserDeviceGroupDto;
import com.admin.common.dto.UserDeviceGroupUpdateDto;
import com.admin.common.lang.R;
import com.admin.entity.DeviceGroup;
import com.admin.entity.User;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;
import java.util.Map;

public interface DeviceGroupService extends IService<DeviceGroup> {

    R createDeviceGroup(DeviceGroupDto deviceGroupDto);

    /**
     * 获取设备组列表：管理员查看全部；普通用户仅查看对自己可见（未绑定用户组或与自身用户组一致）的设备组
     */
    R getAllDeviceGroups(boolean withFlow);

    R listVisibleDeviceGroups(User owner);

    R updateDeviceGroup(DeviceGroupUpdateDto deviceGroupUpdateDto);

    /**
     * 查询某个设备组绑定的用户组ID列表（空列表表示对所有用户可见）
     */
    List<Long> getUserGroupIds(Long deviceGroupId);

    R deleteDeviceGroup(Long id);

    /**
     * 批量删除设备组（同单个删除一样，会尝试一并清理不再被引用的节点）
     * @param ids 设备组ID列表
     */
    R batchDeleteDeviceGroup(List<Long> ids);

    /** 管理员清零选中设备组绑定的节点周期流量。 */
    R clearDeviceGroupFlow(List<Long> ids);

    /**
     * 更新设备组排序
     * @param groups 排序数据，每项包含 id 与 sort
     */
    R reorderDeviceGroups(List<Map<String, Object>> groups);

    /**
     * 批量保存设备组的离线通知覆盖设置（推送通知页「设备组覆盖设置」表格的保存按钮）。
     * 每项包含 id、offlineGraceEnabled、offlineGraceSeconds、offlineRetainEnabled、offlineRetainSeconds，
     * 只更新这 4 个字段，不影响设备组的其余配置。
     */
    R updateOfflineConfig(List<Map<String, Object>> groups);

    // ------------------------- 单端隧道：普通用户自建设备组 -------------------------

    /**
     * 普通用户创建自己名下的单端隧道设备组（入口或出口）；站点未开启该功能时会拒绝
     */
    R createUserDeviceGroup(Integer userId, UserDeviceGroupDto dto);

    /**
     * 普通用户查看自己名下的所有单端隧道设备组
     */
    R listMyDeviceGroups(Integer userId);

    /**
     * 普通用户编辑自己名下的单端隧道设备组；非本人拥有时拒绝
     */
    R updateUserDeviceGroup(Integer userId, UserDeviceGroupUpdateDto dto);

    /**
     * 普通用户删除自己名下的单端隧道设备组；非本人拥有时拒绝
     */
    R deleteUserDeviceGroup(Integer userId, Long id);

    /**
     * 普通用户获取自己名下设备组对应节点的安装指令；非本人拥有时拒绝
     */
    R getMyInstallCommand(Integer userId, Long groupId);

    /**
     * 普通用户重置自己名下设备组对应节点的密钥；非本人拥有时拒绝
     */
    /** 清零自己设备的周期流量；只要有一个不属于该用户就整批拒绝 */
    R clearMyDeviceFlow(Integer userId, java.util.List<Long> ids);

    R resetMySecret(Integer userId, Long groupId);
}
