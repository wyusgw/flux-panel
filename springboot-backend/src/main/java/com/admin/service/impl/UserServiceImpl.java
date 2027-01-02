package com.admin.service.impl;

import java.math.BigDecimal;
import cloud.tianai.captcha.application.ImageCaptchaApplication;
import cloud.tianai.captcha.spring.plugins.secondary.SecondaryVerificationApplication;
import cn.hutool.core.map.MapUtil;
import cn.hutool.core.util.RandomUtil;
import cn.hutool.core.util.StrUtil;
import com.admin.common.dto.*;
import com.admin.common.interceptor.ReadOnlyInterceptor;
import com.admin.common.lang.R;
import com.admin.common.utils.CaptchaProviderUtil;
import com.admin.common.utils.DisplayText;
import com.admin.common.utils.HttpContextUtils;
import com.admin.common.utils.JwtUtil;
import com.admin.common.utils.InviteRegistrationPolicy;
import com.admin.common.utils.HttpContextUtils;
import com.admin.common.utils.LoginAttemptLimiter;
import com.admin.common.utils.Md5Util;
import com.admin.common.utils.NotificationUtil;
import com.admin.common.utils.WebSocketServer;
import com.admin.entity.*;
import com.admin.mapper.UserMapper;
import com.admin.mapper.StatisticsFlowMapper;
import com.admin.mapper.OrderMapper;
import com.admin.mapper.UserTunnelMapper;
import com.admin.service.*;
import com.alibaba.fastjson.JSON;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * <p>
 * 用户服务实现类
 * 提供用户的增删改查功能，包括用户登录、创建、更新、删除和套餐信息查询
 * 支持用户关联数据的级联删除，包括转发和FluxNode服务的清理
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@Slf4j
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    // ========== 常量定义 ==========
    
    /** 用户角色常量 */
    @javax.annotation.Resource
    private com.admin.service.DemoChangeService demoChangeService;

    private static final int ADMIN_ROLE_ID = 0;        // 管理员角色ID
    private static final int DEMO_MODE_ON = 1;         // 演示模式开启：管理员角色，但只读且数据打码
    private static final int DEMO_MODE_OFF = 0;
    private static final int USER_ROLE_ID = 1;         // 普通用户角色ID
    
    /** 用户状态常量 */
    private static final java.security.SecureRandom TELEGRAM_BIND_RANDOM = new java.security.SecureRandom();
    private static final int USER_STATUS_ACTIVE = 1;   // 用户启用状态
    private static final int USER_STATUS_DISABLED = 0; // 用户停用状态
    
    
    /** 成功响应消息 */
    private static final String SUCCESS_CREATE_MSG = "用户创建成功";
    private static final String SUCCESS_UPDATE_MSG = "用户更新成功";
    private static final String SUCCESS_DELETE_MSG = "用户及关联数据删除成功";
    
    /** 错误响应消息 */
    private static final String ERROR_LOGIN_CREDENTIALS = "账号或密码错误";
    private static final String ERROR_ACCOUNT_DISABLED = "账户停用";
    private static final String ERROR_CREATE_FAILED = "用户创建失败";
    private static final String ERROR_UPDATE_FAILED = "用户更新失败";
    private static final String ERROR_DELETE_FAILED = "用户删除失败";
    private static final String ERROR_USER_NOT_FOUND = "用户不存在";
    private static final String ERROR_USERNAME_EXISTS = "用户名已存在";
    private static final String ERROR_USERNAME_TAKEN = "用户名已被其他用户使用";
    private static final String ERROR_CANNOT_DELETE_ADMIN = "不能删除管理员用户";
    private static final String ERROR_CHANGE_SELF_ADMIN = "不能取消自己的管理员权限或封禁自己";
    private static final String ERROR_LAST_ADMIN = "至少要保留一名可用的全权限管理员";
    private static final String ERROR_NEED_FULL_ADMIN = "只有全权限管理员可以操作管理员账号";
    private static final String ERROR_USER_NOT_LOGGED_IN = "用户未登录或token无效";
    private static final String ERROR_GET_PACKAGE_INFO_FAILED = "获取套餐信息失败";
    private static final String ERROR_CURRENT_PASSWORD_WRONG = "当前密码错误";
    private static final String ERROR_PASSWORD_NOT_MATCH = "新密码和确认密码不匹配";

    /** 默认账号密码 */
    private static final String DEFAULT_USERNAME = "admin";
    private static final String DEFAULT_PASSWORD = "admin";
    
    /** 登录响应字段名 */
    private static final String LOGIN_TOKEN_FIELD = "token";
    private static final String LOGIN_NAME_FIELD = "name";
    private static final String LOGIN_ROLE_ID_FIELD = "role_id";
    private static final String LOGIN_REQUIRE_PASSWORD_CHANGE_FIELD = "requirePasswordChange";

    // ========== 依赖注入 ==========
    
    @Resource
    private UserMapper userMapper;
    
    
    @Resource
    private UserTunnelMapper userTunnelMapper;
    

    @Resource
    @Lazy
    private ForwardService forwardService;

    @Resource
    @Lazy
    private InviteCodeService inviteCodeService;

    @Resource
    private InviteTelegramVerification inviteVerification;
    

    @Resource
    UserTunnelService userTunnelService;

    @Resource
    ViteConfigService viteConfigService;

    @Resource
    StatisticsFlowService statisticsFlowService;

    @Resource
    StatisticsFlowMapper statisticsFlowMapper;

    @Resource
    OrderMapper orderMapper;

    @Resource
    private ImageCaptchaApplication application;

    @Resource
    private LoginAttemptLimiter loginAttemptLimiter;

    @Resource
    @Lazy
    private UserGroupService userGroupService;

    @Resource
    @Lazy
    private PackagePlanService packagePlanService;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    @Lazy
    private NotificationUtil notificationUtil;


    // ========== 公共接口实现 ==========

    /** 登录请求的客户端 IP：优先取反向代理带来的 X-Real-IP / X-Forwarded-For，供第三方验证码校验时一起提交 */
    private String clientIp() {
        try {
            javax.servlet.http.HttpServletRequest request = HttpContextUtils.getHttpServletRequest();
            String ip = request.getHeader("X-Real-IP");
            if (StringUtils.isBlank(ip)) {
                String forwarded = request.getHeader("X-Forwarded-For");
                ip = StringUtils.isBlank(forwarded) ? null : forwarded.split(",")[0].trim();
            }
            return StringUtils.isBlank(ip) ? request.getRemoteAddr() : ip;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 用户登录
     * 验证验证码、用户名密码，检查账户状态，生成JWT令牌
     * 
     * @param loginDto 登录数据传输对象
     * @return 登录结果响应，包含令牌和用户信息
     */
    @Override
    public R login(LoginDto loginDto) {

        // 1. 校验内置验证码票据或第三方令牌
        int captchaMode = CaptchaProviderUtil.resolveMode(viteConfigService);
        if (captchaMode == CaptchaProviderUtil.MODE_BUILT_IN) {
            if (StringUtils.isBlank(loginDto.getCaptchaId())) return R.err("验证码校验失败");
            boolean valid = ((SecondaryVerificationApplication) application).secondaryVerification(loginDto.getCaptchaId());
            if (!valid)  return R.err("验证码校验失败");
        } else if (captchaMode != CaptchaProviderUtil.MODE_NONE) {
            if (!CaptchaProviderUtil.verifyToken(viteConfigService, captchaMode, loginDto.getCaptchaToken(), clientIp())) {
                return R.err("验证码校验失败");
            }
        }



        // 2. 验证用户凭据：先看尝试次数，超限时不再比对密码，避免继续猜测
        String clientIp = LoginAttemptLimiter.clientIp(HttpContextUtils.getHttpServletRequest());
        String attemptKey = loginAttemptKey(loginDto.getUsername());
        if (loginAttemptLimiter.isBlocked(attemptKey, clientIp)) {
            return R.err(429, LoginAttemptLimiter.TOO_MANY_ATTEMPTS);
        }
        LoginValidationResult validationResult = validateUserCredentials(loginDto);
        if (validationResult.isHasError()) {
            if (ERROR_LOGIN_CREDENTIALS.equals(validationResult.getErrorMessage())) {
                loginAttemptLimiter.recordFailure(attemptKey, clientIp);
            }
            return R.err(validationResult.getErrorMessage());
        }
        loginAttemptLimiter.recordSuccess(attemptKey, clientIp);

        // 3. 生成令牌并返回用户信息
        User user = validationResult.getUser();
        String token = JwtUtil.generateToken(user);
        
        // 4. 检查是否使用默认账号密码
        boolean requirePasswordChange = isDefaultCredentials(loginDto.getUsername(), loginDto.getPassword());
        
        return R.ok(MapUtil.builder()
                .put(LOGIN_TOKEN_FIELD, token)
                .put(LOGIN_NAME_FIELD, user.getUser())
                .put(LOGIN_ROLE_ID_FIELD, user.getRoleId())
                .put(LOGIN_REQUIRE_PASSWORD_CHANGE_FIELD, requirePasswordChange)
                .build());
    }

    @Override
    public R usernameAvailable(String username) {
        if (!"true".equals(getConfigValue("allow_register"))) {
            return R.err("当前站点已关闭注册");
        }
        String name = StringUtils.trimToEmpty(username);
        if (name.length() < 3 || name.length() > 50) {
            return R.err("用户名长度需在3-50位之间");
        }
        return R.ok(validateUsernameUniqueness(name, null).getCode() == 0);
    }

    /**
     * 用户自助注册
     * 检查是否允许注册、用户名唯一性、两次密码是否一致，创建普通用户
     *
     * @param registerDto 注册数据传输对象
     * @return 注册结果响应
     */
    @Override
    public R register(RegisterDto registerDto) {
        // 1. 检查站点是否开放注册（未配置时默认关闭，需管理员在网站配置中显式开启）
        if (!"true".equals(getConfigValue("allow_register"))) {
            return R.err("当前站点已关闭注册");
        }

        // 2. 校验两次密码是否一致
        if (!registerDto.getPassword().equals(registerDto.getConfirmPassword())) {
            return R.err(ERROR_PASSWORD_NOT_MATCH);
        }

        // 3. 校验用户名唯一性
        R usernameValidationResult = validateUsernameUniqueness(registerDto.getUsername(), null);
        if (usernameValidationResult.getCode() != 0) {
            return usernameValidationResult;
        }

        // 3.1 按邀请码注册策略校验邀请码：disabled-不校验，optional-填了才校验，required-必须填且有效
        String invitePolicy = InviteRegistrationPolicy.resolve(getConfigValue("invite_register_policy"), getConfigValue("invite_enabled"));
        InviteCode inviteCode = null;
        if ("required".equals(invitePolicy)) {
            if (StringUtils.isBlank(registerDto.getInviteCode())) {
                return R.err("请填写邀请码");
            }
            inviteCode = inviteCodeService.validateInviteCode(registerDto.getInviteCode());
            if (inviteCode == null) {
                return R.err("邀请码无效或已用完");
            }
        } else if ("optional".equals(invitePolicy) && StringUtils.isNotBlank(registerDto.getInviteCode())) {
            inviteCode = inviteCodeService.validateInviteCode(registerDto.getInviteCode());
            if (inviteCode == null) {
                return R.err("邀请码无效或已用完");
            }
        }
        // 4. 创建普通用户，默认无套餐、无配额，需管理员或后续购买套餐后才能使用转发功能
        User user = new User();
        user.setUser(registerDto.getUsername());
        user.setPwd(Md5Util.md5(registerDto.getPassword()));
        user.setRoleId(USER_ROLE_ID);
        user.setStatus(USER_STATUS_ACTIVE);
        user.setFlow(BigDecimal.ZERO);
        user.setInFlow(0L);
        user.setOutFlow(0L);
        user.setNum(0);
        user.setExpTime(System.currentTimeMillis());
        user.setFlowResetTime(0L);
        user.setLastFlowResetAt(System.currentTimeMillis());
        user.setWalletBalance(java.math.BigDecimal.ZERO);
        user.setAutoRenew(0);

        long currentTime = System.currentTimeMillis();
        user.setCreatedTime(currentTime);
        user.setUpdatedTime(currentTime);

        if (inviteCode == null) {
            return this.save(user) ? R.ok("注册成功") : R.err(ERROR_CREATE_FAILED);
        }
        user.setInviterId(inviteCode.getInviterId());
        InviteCode validatedCode = inviteCode;
        return transactionTemplate.execute(status -> {
            if ("true".equals(getConfigValue("invite_require_telegram"))) {
                String chatId = inviteVerification.consume(registerDto.getTelegramBindCode());
                if (chatId == null) return R.err("请在 Telegram 机器人私聊中领取有效的注册验证码");
                user.setTelegramChatId(chatId);
            }
            if (!inviteCodeService.consumeInviteCode(validatedCode)) {
                status.setRollbackOnly();
                return R.err("邀请码已失效或已用完，请重试");
            }
            if (!this.save(user)) {
                status.setRollbackOnly();
                return R.err(ERROR_CREATE_FAILED);
            }
            return R.ok("注册成功");
        });
    }

    /**
     * 创建用户
     * 检查用户名唯一性，设置默认属性，加密密码
     * 
     * @param userDto 用户创建数据传输对象
     * @return 创建结果响应
     */
    @Override
    public R createUser(UserDto userDto) {
        // 1. 验证用户名唯一性
        R usernameValidationResult = validateUsernameUniqueness(userDto.getUser(), null);
        if (usernameValidationResult.getCode() != 0) {
            return usernameValidationResult;
        }
        if (Boolean.TRUE.equals(userDto.getAdmin()) && !isCurrentFullAdmin()) {
            return R.err(403, ERROR_NEED_FULL_ADMIN);
        }

        // 2. 构建用户实体并保存
        User user = buildNewUserEntity(userDto);
        R saved = writeWithPackage(user.getPackageId(), () -> this.save(user), ERROR_CREATE_FAILED);
        return saved.getCode() == 0 ? R.ok(SUCCESS_CREATE_MSG) : saved;
    }

    /**
     * 获取所有用户（分页）
     * 支持关键字搜索，排除管理员用户，清除密码信息
     *
     * @return 分页用户列表响应
     */
    @Override
    public R getAllUsers() {
        List<User> users = this.list();
        users.forEach(user -> user.setPwd(null));
        return R.ok(users);
    }

    /**
     * 更新用户信息
     * 验证用户存在性和用户名唯一性，处理密码加密
     * 
     * @param userUpdateDto 用户更新数据传输对象
     * @return 更新结果响应
     */
    @Override
    public R updateUser(UserUpdateDto userUpdateDto) {
        // 1. 验证用户是否存在
        if (!isUserExists(userUpdateDto.getId())) {
            return R.err(ERROR_USER_NOT_FOUND);
        }

        // 2. 验证用户名唯一性
        R usernameValidationResult = validateUsernameUniqueness(userUpdateDto.getUser(), userUpdateDto.getId());
        if (usernameValidationResult.getCode() != 0) {
            return usernameValidationResult;
        }

        // 3. 验证角色变更
        User beforeUpdate = this.getById(userUpdateDto.getId());
        if (beforeUpdate == null) {
            return R.err(ERROR_USER_NOT_FOUND);
        }
        int newRoleId = resolveRoleId(beforeUpdate, userUpdateDto.getAdmin());
        int newDemoMode = resolveDemoMode(beforeUpdate, userUpdateDto.getDemoMode(), newRoleId);
        int newStatus = userUpdateDto.getStatus() != null ? userUpdateDto.getStatus() : beforeUpdate.getStatus();
        // 受限管理员只能管理普通用户，否则可以通过新建或修改管理员绕过自己的权限
        if ((newRoleId == ADMIN_ROLE_ID || Integer.valueOf(ADMIN_ROLE_ID).equals(beforeUpdate.getRoleId())) && !isCurrentFullAdmin()) {
            return R.err(403, ERROR_NEED_FULL_ADMIN);
        }
        R roleChangeResult = validateAdminKept(beforeUpdate, newRoleId, newDemoMode, newStatus);
        if (roleChangeResult.getCode() != 0) {
            return roleChangeResult;
        }

        // 4. 构建更新实体并保存
        Long oldPackageId = beforeUpdate.getPackageId();
        User updateUser = buildUpdateUserEntity(userUpdateDto);
        if ((updateUser.getFlowResetTime() != null && !Objects.equals(beforeUpdate.getFlowResetTime(), updateUser.getFlowResetTime()))
                || !Objects.equals(beforeUpdate.getFlowResetClock(), updateUser.getFlowResetClock())) {
            updateUser.setLastFlowResetAt(System.currentTimeMillis());
        }
        updateUser.setRoleId(newRoleId);
        updateUser.setDemoMode(newDemoMode);
        if (userUpdateDto.getStatus() != null) {
            updateUser.setDisableReason(User.adminSelectedDisableReason(newStatus));
        }
        boolean clearGroup = userUpdateDto.isGroupIdSpecified() && userUpdateDto.getGroupId() == null;
        if (userUpdateDto.isGroupIdSpecified() && (clearGroup || !Objects.equals(beforeUpdate.getGroupId(), userUpdateDto.getGroupId()))) {
            updateUser.setAdditionalGroupIds("");
        } else {
            updateUser.setGroupId(null); // updateById skips unchanged membership, including concurrent assignments.
        }
        boolean clearPackage = userUpdateDto.isPackageIdSpecified() && userUpdateDto.getPackageId() == null;
        Long nextGroup = userUpdateDto.isGroupIdSpecified() ? userUpdateDto.getGroupId() : beforeUpdate.getGroupId();
        boolean scopeChanged = nextGroup != null && nextGroup > 0 && newRoleId != ADMIN_ROLE_ID
                && (userUpdateDto.isGroupIdSpecified() || !Objects.equals(beforeUpdate.getRoleId(), newRoleId));
        BooleanSupplier write = () -> {
            boolean updated = clearGroup || clearPackage
                    ? this.update(updateUser, new UpdateWrapper<User>().eq("id", userUpdateDto.getId())
                        .set(clearGroup, "group_id", null)
                        .set(clearPackage, "package_id", null))
                    : this.updateById(updateUser);
            if (updated && (scopeChanged || clearGroup)) {
                WebSocketServer.broadcastProbeVisibilityAfterCommit();
            }
            return updated;
        };
        R saved = scopeChanged && updateUser.getPackageId() == null
                ? transactionTemplate.execute(status -> writeWithPackage(null, write, ERROR_UPDATE_FAILED))
                : writeWithPackage(updateUser.getPackageId(), write, ERROR_UPDATE_FAILED);
        boolean result = saved.getCode() == 0;

        // 角色变了：两种角色能分配的页面不同，旧设置不再有意义，恢复为新角色的全部页面
        if (result && !Objects.equals(beforeUpdate.getRoleId(), newRoleId)) {
            this.update(new UpdateWrapper<User>().eq("id", userUpdateDto.getId()).set("menu_permissions", null));
        }

        // 关闭演示模式：撤销它还没恢复的改动并清掉权限，下次开启要重新分配
        if (result && isDemoRequested(beforeUpdate.getDemoMode()) && newDemoMode == DEMO_MODE_OFF) {
            demoChangeService.restore(userUpdateDto.getId());
            this.update(new UpdateWrapper<User>().eq("id", userUpdateDto.getId()).set("demo_areas", null).set("demo_restore_time", null));
        }

        // MyBatis-Plus 默认按 NOT_NULL 策略更新，updateById 遇到 null 字段会直接跳过、不会清空数据库里原有的值。
        // 到期时间允许留空表示"永不过期"，如果这次提交就是要把它清空，必须用条件更新显式把该列写成 NULL
        if (result && userUpdateDto.getExpTime() == null) {
            this.update(new UpdateWrapper<User>().eq("id", userUpdateDto.getId()).set("exp_time", null));
        }

        if (result) {
            boolean packageChanged = userUpdateDto.isPackageIdSpecified()
                    && !Objects.equals(oldPackageId, userUpdateDto.getPackageId());
            Long packageAfterUpdate = userUpdateDto.isPackageIdSpecified() ? userUpdateDto.getPackageId() : oldPackageId;
            boolean lostPackage = newRoleId != ADMIN_ROLE_ID && packageAfterUpdate == null
                    && (clearPackage || !Objects.equals(beforeUpdate.getRoleId(), newRoleId));
            if (newStatus == USER_STATUS_DISABLED || lostPackage) {
                String pauseError = pauseUserForwards(userUpdateDto.getId());
                if (pauseError != null) {
                    return R.err("用户信息已保存，部分转发暂停失败：" + pauseError);
                }
            } else if (packageChanged) {
                forwardService.refreshLimitsAfterCommit(Collections.singletonList(userUpdateDto.getId().intValue()));
            }
            return R.ok(SUCCESS_UPDATE_MSG);
        } else {
            return saved;
        }
    }

    @Override
    @Transactional
    public R assignPackage(UserPackageAssignmentDto assignment) {
        PackagePlan plan = packagePlanService.lockPlan(assignment.getPackageId());
        if (plan == null) return R.err("套餐不存在");
        if (PackagePlan.TYPE_TRAFFIC_STACK.equals(plan.effectiveType())) return R.err("可叠加流量包不能分配为用户套餐");

        User user = getOne(new QueryWrapper<User>().eq("id", assignment.getId()).last("FOR UPDATE"));
        if (user == null) return R.err(ERROR_USER_NOT_FOUND);
        if (Integer.valueOf(ADMIN_ROLE_ID).equals(user.getRoleId())) return R.err("管理员不能分配套餐");

        UpdateWrapper<User> update = new UpdateWrapper<User>().eq("id", user.getId())
                .set("package_id", plan.getId()).set("updated_time", System.currentTimeMillis());
        if (assignment.isFlow()) {
            update.set("flow", plan.getTraffic() != null && plan.getTraffic().signum() > 0
                    ? plan.getTraffic() : BigDecimal.valueOf(User.UNLIMITED_TRAFFIC_GB));
        }
        if (assignment.isRules()) {
            update.set("num", plan.getMaxRules() != null && plan.getMaxRules() > 0 ? plan.getMaxRules() : User.UNLIMITED_RULES);
        }
        boolean assignGroups = assignment.isGroup() && !plan.getGroupIds().isEmpty();
        if (assignGroups) update.set("group_id", plan.getGroupId()).set("additional_group_ids", plan.getAdditionalGroupIds());
        if (assignment.isExpiry()) {
            if (!Objects.equals(user.getExpTime(), assignment.getExpectedExpTime())) {
                return R.err("用户到期时间已变更，请刷新后重试");
            }
            long base = Math.max(System.currentTimeMillis(), user.getExpTime() == null ? 0L : user.getExpTime());
            update.set("exp_time", plan.computeExpTime(base));
        }
        if (!update(update)) return R.err(ERROR_UPDATE_FAILED);
        if (assignGroups) {
            WebSocketServer.broadcastProbeVisibilityAfterCommit();
        }
        if (assignment.isLimits() || !Objects.equals(user.getPackageId(), plan.getId())) {
            forwardService.refreshLimitsAfterCommit(Collections.singletonList(user.getId().intValue()));
        }
        return R.ok(SUCCESS_UPDATE_MSG);
    }

    private R writeWithPackage(Long packageId, BooleanSupplier write, String error) {
        if (packageId == null) {
            return write.getAsBoolean() ? R.ok() : R.err(error);
        }
        return transactionTemplate.execute(status -> {
            if (packagePlanService.lockPlan(packageId) == null) {
                return R.err("套餐不存在");
            }
            return write.getAsBoolean() ? R.ok() : R.err(error);
        });
    }

    private String pauseUserForwards(Long userId) {
        String error = null;
        for (Forward forward : forwardService.list(new QueryWrapper<Forward>().eq("user_id", userId))) {
            R result = forwardService.pauseForwardForPolicy(forward.getId(), null);
            if (result.getCode() != 0) {
                error = result.getMsg();
            }
        }
        return error;
    }

    /**
     * 把用户当前套餐的限速重新下发到该用户运行中的规则
     */
    @Override
    public R refreshUserLimits(Long id) {
        if (id == null || this.getById(id) == null) {
            return R.err(ERROR_USER_NOT_FOUND);
        }
        forwardService.refreshLimitsAfterCommit(Collections.singletonList(id.intValue()));
        return R.ok();
    }

    /**
     * 停用账号并清理节点上的转发，确认后再删除用户、隧道权限和流量统计。
     * 
     * @param id 用户ID
     * @return 删除结果响应
     */
    @Override
    public R deleteUser(Long id) {
        return deleteUser(id, false);
    }

    @Override
    public R deleteInvalidUser(Long id) {
        return deleteUser(id, true);
    }

    private R deleteUser(Long id, boolean invalidOnly) {
        // 1. 验证删除条件
        User deleteTarget = this.getById(id);
        if (deleteTarget != null && Integer.valueOf(ADMIN_ROLE_ID).equals(deleteTarget.getRoleId()) && !isCurrentFullAdmin()) {
            return R.err(403, ERROR_NEED_FULL_ADMIN);
        }
        R deleteValidationResult = validateUserDeletion(id);
        if (deleteValidationResult.getCode() != 0) {
            return deleteValidationResult;
        }

        try {
            // 先停用账号。节点未确认删除时保留账号和部署记录，便于重试。
            R disabled = transactionTemplate.execute(status -> {
                User locked = this.getOne(new QueryWrapper<User>().eq("id", id).last("FOR UPDATE"));
                if (locked == null) {
                    return R.err(ERROR_USER_NOT_FOUND);
                }
                R blocker = deletionBlocker(locked, invalidOnly);
                if (blocker != null) {
                    return blocker;
                }
                boolean updated = this.update(null, new UpdateWrapper<User>().eq("id", id)
                        .set("status", USER_STATUS_DISABLED).set("disable_reason", User.DISABLE_REASON_MANUAL)
                        .set("updated_time", System.currentTimeMillis()));
                return updated || User.disabledByAdmin(locked) ? R.ok() : R.err("账号停用失败");
            });
            if (disabled.getCode() != 0) {
                return disabled;
            }
            demoChangeService.restore(id);
            R cleanup = forwardService.deleteForwardsForUser(id);
            if (cleanup.getCode() != 0) {
                return R.err("账号已停用，仍有转发未能删除：" + cleanup.getMsg());
            }
            return transactionTemplate.execute(status -> {
                User locked = this.getOne(new QueryWrapper<User>().eq("id", id).last("FOR UPDATE"));
                if (locked == null) {
                    return R.err(ERROR_USER_NOT_FOUND);
                }
                if (!User.disabledByAdmin(locked)) {
                    return R.err("账号已重新启用，删除已取消");
                }
                R blocker = deletionBlocker(locked, invalidOnly);
                if (blocker != null) {
                    return blocker;
                }
                if (forwardService.count(new QueryWrapper<Forward>().eq("user_id", id)) > 0) {
                    return R.err("账号已停用，仍有转发未能删除");
                }
                inviteCodeService.update(new UpdateWrapper<InviteCode>().eq("inviter_id", id).eq("status", 1)
                        .set("status", 0).set("updated_time", System.currentTimeMillis()));
                this.update(new UpdateWrapper<User>().eq("inviter_id", id).set("inviter_id", null));
                deleteUserTunnelPermissions(id);
                statisticsFlowService.remove(new QueryWrapper<StatisticsFlow>().eq("user_id", id));
                statisticsFlowMapper.deleteHourlyFlow(id);
                if (!this.removeById(id)) {
                    status.setRollbackOnly();
                    return R.err(ERROR_DELETE_FAILED);
                }
                return R.ok(SUCCESS_DELETE_MSG);
            });
        } catch (Exception e) {
            e.printStackTrace();
            return R.err("删除用户时发生错误：" + e.getMessage());
        }
    }

    /**
     * 获取用户套餐信息
     * 包括用户基本信息、隧道权限详情和转发详情
     * 
     * @return 用户套餐信息响应
     */
    @Override
    public R getSubscriptionToken() {
        Integer userId = JwtUtil.getUserIdFromToken();
        User user = userId == null ? null : this.getById(userId);
        if (user == null) {
            return R.err("用户不存在");
        }
        if (StringUtils.isBlank(user.getSubToken())) {
            // 只在还没有 Token 时写入：两个请求同时第一次取地址，也只会有一个生效，大家拿到的是同一个
            this.update(null, new UpdateWrapper<User>().eq("id", user.getId())
                    .and(w -> w.isNull("sub_token").or().eq("sub_token", ""))
                    .set("sub_token", newSubscriptionToken()));
            user = this.getById(userId);
        }
        return R.ok(Collections.singletonMap("token", user.getSubToken()));
    }

    @Override
    public R resetSubscriptionToken() {
        Integer userId = JwtUtil.getUserIdFromToken();
        if (userId == null || this.getById(userId) == null) {
            return R.err("用户不存在");
        }
        String token = newSubscriptionToken();
        boolean updated = this.update(null, new UpdateWrapper<User>().eq("id", userId).set("sub_token", token));
        return updated ? R.ok(Collections.singletonMap("token", token)) : R.err("订阅地址重置失败");
    }

    private R deletionBlocker(User user, boolean invalidOnly) {
        boolean protectedByOrder = orderMapper.selectCount(InvalidCleanupService.protectingOrders(
                new QueryWrapper<Order>().eq("user_id", user.getId()), invalidOnly)) > 0;
        if (invalidOnly) {
            return InvalidCleanupService.isInvalidUser(user, protectedByOrder ? java.util.Set.of(user.getId()) : java.util.Set.of())
                    ? null : R.err("账号已不符合无效账号清理条件");
        }
        return protectedByOrder ? R.err("账号仍有关联的待付款或本地取消充值订单，暂不能删除") : null;
    }

    /** 128 位随机数的十六进制（32 位），猜不出来，也不含账号信息 */
    static String newSubscriptionToken() {
        byte[] bytes = new byte[16];
        new java.security.SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    @Override
    public R getUserPackageInfo() {
        try {
                    // 1. 获取当前用户信息
        CurrentUserInfo currentUser = getCurrentUserInfo();
        if (currentUser.isHasError()) {
            return R.err(currentUser.getErrorMessage());
        }

            // 2. 构建套餐信息
            UserPackageDto packageDto = buildUserPackageDto(currentUser);
            
            return R.ok(packageDto);
        } catch (Exception e) {
            e.printStackTrace();
            return R.err(ERROR_GET_PACKAGE_INFO_FAILED);
        }
    }

    /**
     * 修改账号密码
     * 验证当前密码、新密码确认、用户名唯一性、更新用户账号密码
     * 
     * @param changePasswordDto 修改账号密码数据传输对象
     * @return 修改结果响应
     */
    @Override
    public R reset(ResetFlowDto resetFlowDto) {
        if (Integer.valueOf(1).equals(resetFlowDto.getType())) {
            User user = this.getById(resetFlowDto.getId());
            if (user == null) return R.err(ERROR_USER_NOT_FOUND);
            // 和修改、删除用户一致：管理员账号只有全权限管理员能操作
            if (Integer.valueOf(ADMIN_ROLE_ID).equals(user.getRoleId()) && !isCurrentFullAdmin()) {
                return R.err(403, ERROR_NEED_FULL_ADMIN);
            }
            boolean updated = this.update(null, new UpdateWrapper<User>().eq("id", user.getId())
                    .set("in_flow", 0L).set("out_flow", 0L).set("last_flow_reset_at", System.currentTimeMillis()));
            return updated ? R.ok() : R.err("账号流量重置失败");
        }
        if (Integer.valueOf(2).equals(resetFlowDto.getType())) {
            UserTunnel tunnel = userTunnelService.getById(resetFlowDto.getId());
            if (tunnel == null) return R.err("隧道不存在");
            User owner = this.getById(tunnel.getUserId());
            if (owner != null && Integer.valueOf(ADMIN_ROLE_ID).equals(owner.getRoleId()) && !isCurrentFullAdmin()) {
                return R.err(403, ERROR_NEED_FULL_ADMIN);
            }
            boolean updated = userTunnelService.update(null, new UpdateWrapper<UserTunnel>().eq("id", tunnel.getId())
                    .set("in_flow", 0L).set("out_flow", 0L).set("last_flow_reset_at", System.currentTimeMillis()));
            return updated ? R.ok() : R.err("隧道流量重置失败");
        }
        return R.err("流量重置类型无效");
    }

    /**
     * 更新当前登录用户的自动续费开关
     *
     * @param autoRenew 是否开启自动续费
     * @return 更新结果响应
     */
    @Override
    public R updateAutoRenew(Boolean autoRenew) {
        CurrentUserInfo currentUser = getCurrentUserInfo();
        if (currentUser.isHasError()) {
            return R.err(currentUser.getErrorMessage());
        }

        User updateUser = new User();
        updateUser.setId(currentUser.getUser().getId());
        updateUser.setAutoRenew(Boolean.TRUE.equals(autoRenew) ? 1 : 0);
        updateUser.setUpdatedTime(System.currentTimeMillis());

        boolean result = this.updateById(updateUser);
        return result ? R.ok() : R.err(ERROR_UPDATE_FAILED);
    }

    /**
     * 个人中心「重置密码」：当前密码校验通过后，新密码留空则随机生成；用户名留空表示不修改
     *
     * @param resetPasswordDto 重置密码数据传输对象
     * @return 重置结果响应，若为随机生成密码则在data中返回一次性明文，前端需展示后引导用户重新登录
     */
    @Override
    public R resetPassword(ResetPasswordDto resetPasswordDto) {
        try {
            CurrentUserInfo currentUser = getCurrentUserInfo();
            if (currentUser.isHasError()) {
                return R.err(currentUser.getErrorMessage());
            }

            User user = currentUser.getUser();
            String currentPasswordMd5 = Md5Util.md5(resetPasswordDto.getCurrentPassword());
            if (!user.getPwd().equals(currentPasswordMd5)) {
                return R.err(ERROR_CURRENT_PASSWORD_WRONG);
            }

            // 用户名留空表示不修改；填了且与当前用户名不同才需要校验唯一性
            String newUsername = StringUtils.isBlank(resetPasswordDto.getNewUsername())
                    ? user.getUser() : resetPasswordDto.getNewUsername().trim();
            if (!user.getUser().equals(newUsername)) {
                R usernameValidationResult = validateUsernameUniqueness(newUsername, user.getId());
                if (usernameValidationResult.getCode() != 0) {
                    return usernameValidationResult;
                }
            }

            boolean generated = StringUtils.isBlank(resetPasswordDto.getNewPassword());
            String newPassword = generated ? RandomUtil.randomString(10) : resetPasswordDto.getNewPassword();

            User updateUser = new User();
            updateUser.setId(user.getId());
            updateUser.setUser(newUsername);
            updateUser.setPwd(Md5Util.md5(newPassword));
            updateUser.setSessionVersion(java.util.UUID.randomUUID().toString());
            updateUser.setUpdatedTime(System.currentTimeMillis());

            boolean result = this.update(updateUser, new UpdateWrapper<User>().eq("id", user.getId())
                    .eq("pwd", user.getPwd())
                    .eq(user.getSessionVersion() != null, "session_version", user.getSessionVersion())
                    .isNull(user.getSessionVersion() == null, "session_version"));
            if (!result) {
                return R.err(ERROR_UPDATE_FAILED);
            }

            WebSocketServer.revokeUserSessions(user.getId(), updateUser.getSessionVersion());
            if (generated) {
                Map<String, Object> data = new HashMap<>();
                data.put("generatedPassword", newPassword);
                return R.ok(data);
            }
            return R.ok();
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw e;
        } catch (Exception e) {
            e.printStackTrace();
            return R.err("重置密码时发生错误：" + e.getMessage());
        }
    }

    /**
     * 更新当前登录用户的推送设置（收款信息、设备离线与恢复、自动续费结果、到期提醒、流量提醒）
     *
     * @param notifySettingsDto 推送设置数据传输对象
     * @return 更新结果响应
     */
    @Override
    public R updateNotifySettings(NotifySettingsDto notifySettingsDto) {
        CurrentUserInfo currentUser = getCurrentUserInfo();
        if (currentUser.isHasError()) {
            return R.err(currentUser.getErrorMessage());
        }

        Integer paymentMode = notifySettingsDto.getPaymentMode() != null ? notifySettingsDto.getPaymentMode() : 0;
        Integer deviceMode = notifySettingsDto.getDeviceMode() != null ? notifySettingsDto.getDeviceMode() : 0;
        Integer renewMode = notifySettingsDto.getRenewMode() != null ? notifySettingsDto.getRenewMode() : 1;
        Integer expiryMode = notifySettingsDto.getExpiryMode() != null ? notifySettingsDto.getExpiryMode() : 1;
        Integer flowMode = notifySettingsDto.getFlowMode() != null ? notifySettingsDto.getFlowMode() : 1;
        String deviceGroupsJson = (notifySettingsDto.getDeviceGroupIds() != null && !notifySettingsDto.getDeviceGroupIds().isEmpty())
                ? JSON.toJSONString(notifySettingsDto.getDeviceGroupIds())
                : null;

        boolean result = this.update(new UpdateWrapper<User>()
                .eq("id", currentUser.getUser().getId())
                .set("notify_payment_mode", paymentMode)
                .set("notify_device_mode", deviceMode)
                .set("notify_device_groups", deviceGroupsJson)
                .set("notify_renew_mode", renewMode)
                .set("notify_expiry_mode", expiryMode)
                .set("notify_flow_mode", flowMode)
                .set("updated_time", System.currentTimeMillis()));

        return result ? R.ok() : R.err(ERROR_UPDATE_FAILED);
    }

    /**
     * 生成 Telegram 绑定码，供用户在 Telegram 客户端中向机器人发送 /start 或 /bind 完成绑定
     *
     * @return 绑定码及机器人用户名（用于拼接 t.me 深链）
     */
    @Override
    public R getTelegramBindCode() {
        CurrentUserInfo currentUser = getCurrentUserInfo();
        if (currentUser.isHasError()) {
            return R.err(currentUser.getErrorMessage());
        }

        if (!notificationUtil.isTelegramEnabled()) {
            return R.err(409, "本站未启用 Telegram Bot");
        }

        String code = generateTelegramBindCode();
        long now = System.currentTimeMillis();

        boolean result = this.update(new UpdateWrapper<User>()
                .eq("id", currentUser.getUser().getId())
                .set("telegram_bind_code", code)
                .set("telegram_bind_time", now)
                .set("updated_time", now));
        if (!result) {
            return R.err(ERROR_UPDATE_FAILED);
        }

        Map<String, Object> data = new HashMap<>();
        data.put("code", code);
        data.put("botUsername", getConfigValue("telegram_bot_username"));
        return R.ok(data);
    }

    /**
     * 绑定码由安全随机数生成，16 位十六进制（64 位）。机器人不限制尝试次数，
     * 原来的 6 位数字在有效期内可以被猜中，把别人的账号绑到自己的 Telegram 上接收通知。
     */
    static String generateTelegramBindCode() {
        byte[] bytes = new byte[8];
        TELEGRAM_BIND_RANDOM.nextBytes(bytes);
        return java.util.HexFormat.of().formatHex(bytes);
    }

    /**
     * 取消 Telegram 关联
     *
     * @return 取消结果响应
     */
    @Override
    public R unbindTelegram() {
        CurrentUserInfo currentUser = getCurrentUserInfo();
        if (currentUser.isHasError()) {
            return R.err(currentUser.getErrorMessage());
        }

        boolean result = this.update(new UpdateWrapper<User>()
                .eq("id", currentUser.getUser().getId())
                .set("telegram_chat_id", null)
                .set("telegram_bind_code", null)
                .set("telegram_bind_time", null)
                .set("updated_time", System.currentTimeMillis()));

        return result ? R.ok() : R.err(ERROR_UPDATE_FAILED);
    }

    /**
     * 管理员在站点设置中发送测试消息，验证 Bot Token 与自身 Telegram 绑定是否配置正确
     *
     * @return 发送结果响应
     */
    @Override
    public R sendTelegramTestMessage() {
        CurrentUserInfo currentUser = getCurrentUserInfo();
        if (currentUser.isHasError()) {
            return R.err(currentUser.getErrorMessage());
        }

        User user = currentUser.getUser();
        if (StringUtils.isBlank(user.getTelegramChatId())) {
            return R.err("请先在个人中心绑定 Telegram 后再测试");
        }

        boolean sent = notificationUtil.sendTestMessage(user);
        return sent ? R.ok("测试消息已发送，请查看 Telegram") : R.err("发送失败，请检查 Bot Token 配置是否正确");
    }

    // ========== 私有辅助方法 ==========


    /**
     * 验证用户登录凭据
     * 
     * @param loginDto 登录数据传输对象
     * @return 登录验证结果
     */
    private LoginValidationResult validateUserCredentials(LoginDto loginDto) {
        User user = this.getOne(new QueryWrapper<User>().eq("user", loginDto.getUsername()));
        if (user == null) {
            return LoginValidationResult.error(ERROR_LOGIN_CREDENTIALS);
        }
        
        if (!user.getPwd().equals(Md5Util.md5(loginDto.getPassword()))) {
            return LoginValidationResult.error(ERROR_LOGIN_CREDENTIALS);
        }
        
        // 因到期停用的账号允许登录，否则无法自助续费；规则相关操作仍由状态和额度校验拦截
        if (user.getStatus() == USER_STATUS_DISABLED && !User.disabledByExpiry(user)) {
            return LoginValidationResult.error(ERROR_ACCOUNT_DISABLED);
        }
        
        return LoginValidationResult.success(user);
    }

    @Override
    public String loginAttemptKey(String username) {
        // 账号存在时用 ID，不管用什么写法都算同一个账号；用 LIMIT 1 是因为用户名没有唯一索引，重复记录不能让这里报错
        User user = this.getOne(new QueryWrapper<User>().eq("user", username).last("LIMIT 1"));
        if (user != null) {
            return "id:" + user.getId();
        }
        return "name:" + (username == null ? "" : username.trim().toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * 检查是否使用默认账号密码
     * 
     * @param username 用户名
     * @param password 密码
     * @return 是否是默认凭据
     */
    private boolean isDefaultCredentials(String username, String password) {
        return DEFAULT_USERNAME.equals(username) && DEFAULT_PASSWORD.equals(password);
    }

    /**
     * 验证用户名唯一性
     * 
     * @param username 用户名
     * @param excludeUserId 排除的用户ID（用于更新时排除自己）
     * @return 验证结果响应
     */
    private R validateUsernameUniqueness(String username, Long excludeUserId) {
        QueryWrapper<User> queryWrapper = new QueryWrapper<User>().eq("`user`", username);
        if (excludeUserId != null) {
            queryWrapper.ne("id", excludeUserId);
        }
        
        if (this.count(queryWrapper) > 0) {
            String errorMsg = excludeUserId != null ? ERROR_USERNAME_TAKEN : ERROR_USERNAME_EXISTS;
            return R.err(errorMsg);
        }
        
        return R.ok();
    }

    /**
     * 构建新用户实体对象
     * 
     * @param userDto 用户创建DTO
     * @return 构建完成的用户对象
     */
    private User buildNewUserEntity(UserDto userDto) {
        User user = new User();
        BeanUtils.copyProperties(userDto, user);
        user.setFlowResetClock(normalizeResetClock(userDto.getFlowResetClock()));
        user.setLastFlowResetAt(System.currentTimeMillis());
        
        // 设置加密密码
        user.setPwd(Md5Util.md5(userDto.getPwd()));
        
        // 设置默认属性
        user.setStatus(userDto.getStatus() != null ? userDto.getStatus() : USER_STATUS_ACTIVE);
        user.setDisableReason(User.adminSelectedDisableReason(user.getStatus()));
        user.setDemoMode(Boolean.TRUE.equals(userDto.getAdmin()) && isDemoRequested(userDto.getDemoMode()) ? DEMO_MODE_ON : DEMO_MODE_OFF);
        user.setRoleId(Boolean.TRUE.equals(userDto.getAdmin()) ? ADMIN_ROLE_ID : USER_ROLE_ID);
        
        // 设置时间戳
        long currentTime = System.currentTimeMillis();
        user.setCreatedTime(currentTime);
        user.setUpdatedTime(currentTime);
        
        return user;
    }

    private static boolean isDemoRequested(Integer demoMode) {
        return Integer.valueOf(DEMO_MODE_ON).equals(demoMode);
    }

    /** 编辑后的演示模式：只有管理员才能开启，不是管理员时一定关闭。只改部分字段的调用（如更换套餐）不传，保持原样 */
    static int resolveDemoMode(User target, Integer demoMode, int newRoleId) {
        if (newRoleId != ADMIN_ROLE_ID) {
            return DEMO_MODE_OFF;
        }
        Integer effective = demoMode != null ? demoMode : target.getDemoMode();
        return isDemoRequested(effective) ? DEMO_MODE_ON : DEMO_MODE_OFF;
    }

    /** 编辑后的角色，只由管理员开关决定，和演示模式无关；不传时保持原样 */
    static int resolveRoleId(User target, Boolean admin) {
        if (admin == null) {
            return target.getRoleId();
        }
        return admin ? ADMIN_ROLE_ID : USER_ROLE_ID;
    }

    private boolean isCurrentFullAdmin() {
        User me = this.getById(JwtUtil.getUserIdFromToken());
        return me != null && Integer.valueOf(ADMIN_ROLE_ID).equals(me.getRoleId()) && me.getMenuPermissions() == null;
    }

    /** 不能让自己失去管理员权限，也不能让系统里没有可用的管理员，否则再也进不了后台 */
    private R validateAdminKept(User target, int newRoleId, int newDemoMode, int newStatus) {
        boolean wasActiveAdmin = isRealAdmin(target) && target.getMenuPermissions() == null
                && !Integer.valueOf(USER_STATUS_DISABLED).equals(target.getStatus());
        boolean willBeActiveAdmin = newRoleId == ADMIN_ROLE_ID && newDemoMode == DEMO_MODE_OFF && newStatus != USER_STATUS_DISABLED;
        if (!wasActiveAdmin || willBeActiveAdmin) {
            return R.ok();
        }
        if (target.getId().intValue() == JwtUtil.getUserIdFromToken()) {
            return R.err(ERROR_CHANGE_SELF_ADMIN);
        }
        long otherAdmins = this.count(new QueryWrapper<User>()
                .eq("role_id", ADMIN_ROLE_ID).eq("demo_mode", DEMO_MODE_OFF)
                .ne("status", USER_STATUS_DISABLED).ne("id", target.getId()).isNull("menu_permissions"));
        return otherAdmins > 0 ? R.ok() : R.err(ERROR_LAST_ADMIN);
    }

    /** 真管理员：管理员角色且不是演示账号。不能被删除，要先取消管理员 */
    private static boolean isRealAdmin(User user) {
        return user.getRoleId() != null && user.getRoleId() == ADMIN_ROLE_ID
                && !Integer.valueOf(DEMO_MODE_ON).equals(user.getDemoMode());
    }

    /**
     * 检查用户是否存在
     * 
     * @param userId 用户ID
     * @return 用户是否存在
     */
    private boolean isUserExists(Long userId) {
        return this.getById(userId) != null;
    }

    /** 流量重置时刻留空时按 00:00（每月重置日 0 点整）处理 */
    private String normalizeResetClock(String clock) {
        return StrUtil.isBlank(clock) ? "00:00" : clock.trim();
    }

    /**
     * 构建用户更新实体对象
     * 
     * @param userUpdateDto 用户更新DTO
     * @return 构建完成的更新对象
     */
    private User buildUpdateUserEntity(UserUpdateDto userUpdateDto) {
        User user = new User();
        BeanUtils.copyProperties(userUpdateDto, user);
        if (userUpdateDto.getUsedFlowGiB() != null) {
            long usedBytes = userUpdateDto.getUsedFlowGiB()
                    .multiply(BigDecimal.valueOf(User.BYTES_PER_GB))
                    .setScale(0, java.math.RoundingMode.HALF_UP)
                    .longValueExact();
            user.setInFlow(usedBytes);
            user.setOutFlow(0L);
        }
        // 列是 NOT NULL DEFAULT '00:00'，且 updateById 会跳过 null，所以留空时显式写成 00:00，保证能把自定义时刻改回默认
        user.setFlowResetClock(normalizeResetClock(userUpdateDto.getFlowResetClock()));
        
        // 处理密码更新
        if (StrUtil.isNotBlank(userUpdateDto.getPwd())) {
            user.setPwd(Md5Util.md5(userUpdateDto.getPwd()));
        } else {
            user.setPwd(null); // 不更新密码字段
        }
        
        // 设置更新时间
        user.setUpdatedTime(System.currentTimeMillis());
        
        return user;
    }

    /**
     * 验证用户删除条件
     * 
     * @param userId 用户ID
     * @return 验证结果响应
     */
    private R validateUserDeletion(Long userId) {
        User user = this.getById(userId);
        if (user == null) {
            return R.err(ERROR_USER_NOT_FOUND);
        }

        if (isRealAdmin(user)) {
            return R.err(ERROR_CANNOT_DELETE_ADMIN);
        }

        return R.ok();
    }

    /**
     * 删除用户隧道权限
     * 
     * @param userId 用户ID
     */
    private void deleteUserTunnelPermissions(Long userId) {
        QueryWrapper<UserTunnel> userTunnelQuery = new QueryWrapper<>();
        userTunnelQuery.eq("user_id", userId);
        userTunnelMapper.delete(userTunnelQuery);
    }

    /**
     * 获取当前用户信息
     * 
     * @return 当前用户信息结果
     */
    private CurrentUserInfo getCurrentUserInfo() {
        Integer userId = JwtUtil.getUserIdFromToken();
        Integer roleId = JwtUtil.getRoleIdFromToken();
        
        if (userId == null) {
            return CurrentUserInfo.error(ERROR_USER_NOT_LOGGED_IN);
        }
        
        User user = this.getById(userId);
        if (user == null) {
            return CurrentUserInfo.error(ERROR_USER_NOT_FOUND);
        }
        
        return CurrentUserInfo.success(user, roleId);
    }

    /**
     * 构建用户套餐信息DTO
     * 
     * @param currentUser 当前用户信息
     * @return 用户套餐信息DTO
     */
    private UserPackageDto buildUserPackageDto(CurrentUserInfo currentUser) {
        User user = currentUser.getUser();
        Integer roleId = currentUser.getRoleId();
        
        // 1. 构造用户基本信息
        UserPackageDto.UserInfoDto userInfo = buildUserInfoDto(user);
        
        // 2. 获取隧道权限详情
        List<UserPackageDto.UserTunnelDetailDto> tunnelPermissions = getTunnelPermissions(user.getId());
        
        // 3. 获取转发详情
        List<UserPackageDto.UserForwardDetailDto> forwards = userMapper.getUserForwardDetails(user.getId().intValue());

        // 4. 查询最近24小时流量信息，没有的补0
        List<StatisticsFlow> statisticsFlows = getLast24HoursFlowStatistics(user.getId());
        
        // 5. 构造返回结果
        UserPackageDto packageDto = new UserPackageDto();
        packageDto.setUserInfo(userInfo);
        packageDto.setTunnelPermissions(tunnelPermissions);
        packageDto.setForwards(forwards);
        packageDto.setStatisticsFlows(statisticsFlows);
        
        return packageDto;
    }

    /**
     * 构建用户基本信息DTO
     * 
     * @param user 用户对象
     * @return 用户基本信息DTO
     */
    private UserPackageDto.UserInfoDto buildUserInfoDto(User user) {
        UserPackageDto.UserInfoDto userInfo = new UserPackageDto.UserInfoDto();
        userInfo.setId(user.getId());
        userInfo.setUser(user.getUser());
        userInfo.setStatus(user.getStatus());
        userInfo.setFlow(user.getFlow());
        userInfo.setInFlow(user.getInFlow());
        userInfo.setOutFlow(user.getOutFlow());
        userInfo.setNum(user.getNum());
        userInfo.setExpTime(user.getExpTime());
        userInfo.setRenewalState(user.renewalState());
        userInfo.setFlowResetTime(user.getFlowResetTime());
        userInfo.setFlowResetClock(user.getFlowResetClock());
        userInfo.setCreatedTime(user.getCreatedTime());
        userInfo.setUpdatedTime(user.getUpdatedTime());
        userInfo.setGroupId(user.getGroupId());
        userInfo.setPackageId(user.getPackageId());
        userInfo.setWalletBalance(user.getWalletBalance());
        userInfo.setAutoRenew(user.getAutoRenew());
        userInfo.setTelegramBound(StringUtils.isNotBlank(user.getTelegramChatId()));
        userInfo.setNotifyPaymentMode(user.getNotifyPaymentMode() != null ? user.getNotifyPaymentMode() : 0);
        userInfo.setNotifyDeviceMode(user.getNotifyDeviceMode() != null ? user.getNotifyDeviceMode() : 0);
        userInfo.setNotifyDeviceGroupIds(parseDeviceGroupIds(user.getNotifyDeviceGroups()));
        userInfo.setNotifyRenewMode(user.getNotifyRenewMode() != null ? user.getNotifyRenewMode() : 1);
        userInfo.setNotifyExpiryMode(user.getNotifyExpiryMode() != null ? user.getNotifyExpiryMode() : 1);
        userInfo.setNotifyFlowMode(user.getNotifyFlowMode() != null ? user.getNotifyFlowMode() : 1);

        List<Long> groupIds = user.getGroupIds();
        if (!groupIds.isEmpty()) {
            Map<Long, String> names = new HashMap<>();
            for (UserGroup group : userGroupService.listByIds(groupIds)) {
                if (!DisplayText.isBlank(group.getName())) {
                    names.put(group.getId(), group.getName());
                }
            }
            userInfo.setGroupName(groupIds.stream().map(id -> names.getOrDefault(id, "#" + id))
                    .collect(java.util.stream.Collectors.joining("、")));
        }
        if (user.getPackageId() != null) {
            PackagePlan packagePlan = packagePlanService.getById(user.getPackageId());
            if (packagePlan != null) {
                userInfo.setPackageName(packagePlan.getName());
                userInfo.setRenewalPrice(packagePlan.getPrice() == null ? BigDecimal.ZERO : packagePlan.getPrice());
            }
        }

        return userInfo;
    }

    /**
     * 解析设备离线推送范围的JSON字符串为ID列表，解析失败或为空时返回空列表
     */
    private List<Long> parseDeviceGroupIds(String json) {
        if (StringUtils.isBlank(json)) {
            return Collections.emptyList();
        }
        try {
            return JSON.parseArray(json, Long.class);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    /**
     * 读取单个站点配置值（如 telegram_bot_username），不存在时返回null
     */
    private String getConfigValue(String name) {
        ViteConfig config = viteConfigService.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        return config != null ? config.getValue() : null;
    }

    /**
     * 获取隧道权限详情
     * 
     * @param userId 用户ID
     * @return 隧道权限详情列表
     */
    private List<UserPackageDto.UserTunnelDetailDto> getTunnelPermissions(Long userId) {
        return userMapper.getUserTunnelDetails(userId.intValue());
    }

    /**
     * 获取用户最近24小时的流量统计数据，没有数据的时间点补0
     * 
     * @param userId 用户ID
     * @return 最近24小时流量统计列表
     */
    private List<StatisticsFlow> getLast24HoursFlowStatistics(Long userId) {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        java.time.ZonedDateTime currentHour = java.time.ZonedDateTime.now(zone)
                .truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        long start = currentHour.minusHours(23).toInstant().toEpochMilli();
        long end = currentHour.plusHours(1).toInstant().toEpochMilli();
        // Legacy snapshots used the end of the hour, while billed rows use its start.
        long legacyStart = currentHour.minusHours(22).toInstant().toEpochMilli();
        long legacyEnd = currentHour.plusHours(2).toInstant().toEpochMilli();
        List<StatisticsFlow> recent = statisticsFlowService.list(new QueryWrapper<StatisticsFlow>()
                .eq("user_id", userId).ge("created_time", legacyStart).lt("created_time", legacyEnd)
                .orderByDesc("created_time", "id"));
        Map<Long, StatisticsFlow> byHour = new HashMap<>();
        for (StatisticsFlow row : recent) {
            long hour = java.time.Instant.ofEpochMilli(row.getCreatedTime()).atZone(zone)
                    .truncatedTo(java.time.temporal.ChronoUnit.HOURS).minusHours(1).toInstant().toEpochMilli();
            byHour.putIfAbsent(hour, row);
        }

        for (StatisticsFlow row : statisticsFlowMapper.listHourlyFlow(userId, start, end)) {
            StatisticsFlow legacy = byHour.get(row.getCreatedTime());
            if (legacy != null) {
                long previousBytes = Objects.requireNonNullElse(legacy.getFlow(), 0L);
                long billedBytes = Objects.requireNonNullElse(row.getFlow(), 0L);
                row.setFlow(previousBytes + Math.min(billedBytes, Long.MAX_VALUE - previousBytes));
            }
            byHour.put(row.getCreatedTime(), row);
        }
        List<StatisticsFlow> result = new ArrayList<>(24);
        for (int i = 0; i < 24; i++) {
            java.time.ZonedDateTime hour = currentHour.minusHours(i);
            long timestamp = hour.toInstant().toEpochMilli();
            StatisticsFlow row = byHour.get(timestamp);
            if (row == null) {
                row = new StatisticsFlow();
                row.setUserId(userId);
                row.setFlow(0L);
                row.setTotalFlow(0L);
            }
            row.setTime(hour.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")));
            row.setCreatedTime(timestamp);
            result.add(row);
        }
        return result;
    }

    // ========== 内部数据类 ==========

    /**
     * 登录验证结果封装类
     */
    @Data
    private static class LoginValidationResult {
        private final boolean hasError;
        private final String errorMessage;
        private final User user;

        private LoginValidationResult(boolean hasError, String errorMessage, User user) {
            this.hasError = hasError;
            this.errorMessage = errorMessage;
            this.user = user;
        }

        public static LoginValidationResult success(User user) {
            return new LoginValidationResult(false, null, user);
        }

        public static LoginValidationResult error(String errorMessage) {
            return new LoginValidationResult(true, errorMessage, null);
        }
    }

    /**
     * 当前用户信息封装类
     */
    @Data
    private static class CurrentUserInfo {
        private final boolean hasError;
        private final String errorMessage;
        private final User user;
        private final Integer roleId;

        private CurrentUserInfo(boolean hasError, String errorMessage, User user, Integer roleId) {
            this.hasError = hasError;
            this.errorMessage = errorMessage;
            this.user = user;
            this.roleId = roleId;
        }

        public static CurrentUserInfo success(User user, Integer roleId) {
            return new CurrentUserInfo(false, null, user, roleId);
        }

        public static CurrentUserInfo error(String errorMessage) {
            return new CurrentUserInfo(true, errorMessage, null, null);
        }
    }
}
