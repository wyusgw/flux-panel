package com.admin.service;

import com.admin.common.dto.*;
import com.admin.common.lang.R;
import com.admin.entity.User;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 *  服务类
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
public interface UserService extends IService<User> {

    R login(LoginDto loginDto);

    /** 密码尝试计数用的账号标识：MySQL 比较用户名时忽略大小写、重音和末尾空格，同一账号有多种写法 */
    String loginAttemptKey(String username);

    R register(RegisterDto registerDto);

    R usernameAvailable(String username);

    R createUser(UserDto userDto);

    R getAllUsers();

    R updateUser(UserUpdateDto userUpdateDto);

    R assignPackage(UserPackageAssignmentDto assignment);

    R deleteUser(Long id);

    R deleteInvalidUser(Long id);

    /**
     * 把用户当前套餐的限速重新下发到该用户运行中的规则（编辑用户套餐时勾选「更新限速」）
     */
    R refreshUserLimits(Long id);

    R getUserPackageInfo();

    /** 当前账号的订阅流量 Token，没有时生成 */
    R getSubscriptionToken();

    /** 重新生成当前账号的订阅流量 Token，原来的订阅地址立即失效 */
    R resetSubscriptionToken();
    
    R reset(ResetFlowDto resetFlowDto);

    R updateAutoRenew(Boolean autoRenew);

    R resetPassword(ResetPasswordDto resetPasswordDto);

    R updateNotifySettings(NotifySettingsDto notifySettingsDto);

    R getTelegramBindCode();

    R unbindTelegram();

    R sendTelegramTestMessage();
}
