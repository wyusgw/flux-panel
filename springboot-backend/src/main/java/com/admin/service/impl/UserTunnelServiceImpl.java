package com.admin.service.impl;

import com.admin.common.dto.UserTunnelDto;
import com.admin.common.dto.UserTunnelQueryDto;
import com.admin.common.dto.UserTunnelUpdateDto;
import com.admin.common.dto.UserTunnelWithDetailDto;
import com.admin.common.lang.R;
import com.admin.entity.UserTunnel;
import com.admin.mapper.UserTunnelMapper;
import com.admin.service.UserTunnelService;
import com.admin.service.ForwardService;
import com.admin.entity.Forward;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * <p>
 * 用户隧道权限服务实现类
 * 提供用户隧道权限的分配、查询、更新和删除功能
 * 支持流量限制、数量限制、过期时间和限速规则的管理
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@Service
public class UserTunnelServiceImpl extends ServiceImpl<UserTunnelMapper, UserTunnel> implements UserTunnelService {

    // ========== 常量定义 ==========
    
    /** 成功响应消息 */
    private static final String SUCCESS_ASSIGN_MSG = "用户隧道权限分配成功";
    private static final String SUCCESS_REMOVE_MSG = "用户隧道权限删除成功";
    private static final String SUCCESS_UPDATE_FLOW_MSG = "用户隧道流量限制更新成功";
    private static final String SUCCESS_UPDATE_MSG = "用户隧道权限更新成功";
    
    /** 错误响应消息 */
    private static final String ERROR_ASSIGN_FAILED = "用户隧道权限分配失败";
    private static final String ERROR_PERMISSION_EXISTS = "该用户已拥有此隧道权限";
    private static final String ERROR_PERMISSION_NOT_FOUND = "未找到对应的用户隧道权限记录";
    private static final String ERROR_USER_TUNNEL_NOT_EXISTS = "用户隧道权限不存在";
    private static final String ERROR_NOT_EXISTS = "不存在";
    private static final String ERROR_UPDATE_FAILED = "用户隧道权限更新失败";

    // ========== 依赖注入 ==========
    
    @Autowired
    @Lazy
    private ForwardService forwardService;
    
    // ========== 公共接口实现 ==========

    /**
     * 分配用户隧道权限
     * 检查权限是否已存在，避免重复分配
     * 
     * @param userTunnelDto 用户隧道权限分配数据传输对象
     * @return 分配结果响应
     */
    @Override
    public R assignUserTunnel(UserTunnelDto userTunnelDto) {
        // 1. 检查权限是否已存在
        if (isUserTunnelPermissionExists(userTunnelDto.getUserId(), userTunnelDto.getTunnelId())) {
            return R.err(ERROR_PERMISSION_EXISTS);
        }
        
        // 2. 创建用户隧道权限实体并保存
        UserTunnel userTunnel = buildUserTunnelEntity(userTunnelDto);
        // 设置默认状态为启用
        userTunnel.setStatus(1);
        userTunnel.setLastFlowResetAt(System.currentTimeMillis());
        boolean success = this.save(userTunnel);
        
        if (success) {
            return R.ok(SUCCESS_ASSIGN_MSG);
        }
        
        return R.err(ERROR_ASSIGN_FAILED);
    }

    /**
     * 获取用户隧道权限列表
     * 通过连表查询获取用户隧道权限及隧道详细信息
     * 
     * @param queryDto 用户隧道权限查询数据传输对象
     * @return 用户隧道权限详情列表响应
     */
    @Override
    public R getUserTunnelList(UserTunnelQueryDto queryDto) {
        List<UserTunnelWithDetailDto> userTunnelDetails = getUserTunnelDetailsFromDatabase(queryDto.getUserId());
        return R.ok(userTunnelDetails);
    }

    /**
     * 删除用户隧道权限
     * 
     * @param id 用户隧道权限ID
     * @return 删除结果响应
     */
    @Override
    public synchronized R removeUserTunnel(Integer id) {
        UserTunnel grant = this.getById(id);
        if (grant == null) {
            return R.err(ERROR_PERMISSION_NOT_FOUND);
        }
        if (!Integer.valueOf(0).equals(grant.getStatus())
                && !this.update(null, new UpdateWrapper<UserTunnel>().eq("id", id).set("status", 0))) {
            return R.err("无法禁用隧道权限");
        }

        R cleanup = forwardService.deleteForwardsForGrant(grant);
        if (cleanup.getCode() != 0) {
            return R.err("权限已禁用，仍有转发未能删除：" + cleanup.getMsg());
        }
        return this.removeById(id) ? R.ok(SUCCESS_REMOVE_MSG) : R.err("权限已禁用，删除记录失败");
    }

    /**
     * 更新用户隧道权限，禁用时暂停关联的转发。
     * 
     * @param updateDto 用户隧道权限更新数据传输对象
     * @return 更新结果响应
     */
    @Override
    public synchronized R updateUserTunnel(UserTunnelUpdateDto updateDto) {
        // 1. 验证用户隧道权限是否存在
        UserTunnel existingUserTunnel = this.getById(updateDto.getId());
        if (existingUserTunnel == null) {
            return R.err(ERROR_USER_TUNNEL_NOT_EXISTS);
        }

        // 2. 更新状态（启用/禁用），其余额度字段已不再由管理员单独设置
        boolean success = this.update(null, new UpdateWrapper<UserTunnel>().eq("id", updateDto.getId())
                .set("status", updateDto.getStatus()));
        if (!success) {
            return R.err(ERROR_UPDATE_FAILED);
        }
        if (Integer.valueOf(0).equals(updateDto.getStatus())) {
            List<Forward> forwards = forwardService.list(new QueryWrapper<Forward>()
                    .eq("user_id", existingUserTunnel.getUserId()).eq("tunnel_id", existingUserTunnel.getTunnelId()));
            String error = null;
            for (Forward forward : forwards) {
                R result = forwardService.pauseForwardForPolicy(forward.getId(), null);
                if (result.getCode() != 0) {
                    error = result.getMsg();
                }
            }
            if (error != null) {
                return R.err("权限已禁用，部分转发暂停失败：" + error);
            }
        }
        return R.ok(SUCCESS_UPDATE_MSG);
    }

    // ========== 私有辅助方法 ==========

    /**
     * 检查用户隧道权限是否已存在
     * 
     * @param userId 用户ID
     * @param tunnelId 隧道ID
     * @return 权限是否已存在
     */
    private boolean isUserTunnelPermissionExists(Integer userId, Integer tunnelId) {
        QueryWrapper<UserTunnel> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("user_id", userId).eq("tunnel_id", tunnelId);
        UserTunnel existingUserTunnel = this.getOne(queryWrapper);
        return existingUserTunnel != null;
    }

    /**
     * 构建用户隧道权限实体对象
     * 
     * @param userTunnelDto 用户隧道权限DTO
     * @return 构建完成的用户隧道权限对象
     */
    private UserTunnel buildUserTunnelEntity(UserTunnelDto userTunnelDto) {
        UserTunnel userTunnel = new UserTunnel();
        BeanUtils.copyProperties(userTunnelDto, userTunnel);
        return userTunnel;
    }

    /**
     * 从数据库获取用户隧道权限详情
     * 
     * @param userId 用户ID
     * @return 用户隧道权限详情列表
     */
    private List<UserTunnelWithDetailDto> getUserTunnelDetailsFromDatabase(Integer userId) {
        return this.baseMapper.getUserTunnelWithDetails(userId);
    }

}
