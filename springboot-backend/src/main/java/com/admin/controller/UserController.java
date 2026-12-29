package com.admin.controller;


import com.admin.common.aop.LogAnnotation;
import com.admin.common.annotation.RequireRole;
import com.admin.common.dto.*;
import com.admin.common.lang.R;
import com.admin.common.utils.JwtUtil;
import com.admin.entity.User;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author QAQ
 * @since 2025-06-03
 */
@RestController
@CrossOrigin
@RequestMapping("/api/v1/user")
public class UserController extends BaseController {

    @LogAnnotation
    @PostMapping("/login")
    public R login(@Validated @RequestBody LoginDto loginDto) {
        return userService.login(loginDto);
    }

    @PostMapping("/usernameAvailable")
    public R usernameAvailable(@RequestBody Map<String, String> params) {
        return userService.usernameAvailable(params.get("username"));
    }

    @LogAnnotation
    @PostMapping("/register")
    public R register(@Validated @RequestBody RegisterDto registerDto) {
        return userService.register(registerDto);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/create")
    public R create(@Validated @RequestBody UserDto userDto) {
        return userService.createUser(userDto);
    }


    @LogAnnotation
    @RequireRole
    @PostMapping("/list")
    public R readAll() {
        return userService.getAllUsers();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/update")
    public R update(@Validated @RequestBody UserUpdateDto userUpdateDto) {
        return userService.updateUser(userUpdateDto);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/assignPackage")
    public R assignPackage(@Validated @RequestBody UserPackageAssignmentDto assignment) {
        return userService.assignPackage(assignment);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/delete")
    public R delete(@RequestBody Map<String, Object> params) {
        Long id = Long.valueOf(params.get("id").toString());
        return userService.deleteUser(id);
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/refreshLimits")
    public R refreshLimits(@RequestBody Map<String, Object> params) {
        Object id = params.get("id");
        return userService.refreshUserLimits(id == null ? null : Long.valueOf(id.toString()));
    }

    @LogAnnotation
    @PostMapping("/package")
    public R getUserPackageInfo() {
        return userService.getUserPackageInfo();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/reset")
    public R reset(@Validated @RequestBody ResetFlowDto resetFlowDto) {
        return userService.reset(resetFlowDto);
    }

    @LogAnnotation
    @PostMapping("/autoRenew")
    public R updateAutoRenew(@RequestBody Map<String, Object> params) {
        Boolean autoRenew = Boolean.valueOf(String.valueOf(params.get("autoRenew")));
        return userService.updateAutoRenew(autoRenew);
    }

    /** 个人中心「订阅流量」：取当前账号的订阅 Token（没有时生成） */
    @LogAnnotation
    @PostMapping("/subscriptionToken")
    public R subscriptionToken() {
        return userService.getSubscriptionToken();
    }

    /** 个人中心「订阅流量」：重置订阅 Token，原来的订阅地址立即失效 */
    @LogAnnotation
    @PostMapping("/resetSubscriptionToken")
    public R resetSubscriptionToken() {
        return userService.resetSubscriptionToken();
    }

    @LogAnnotation
    @PostMapping("/resetPassword")
    public R resetPassword(@Validated @RequestBody ResetPasswordDto resetPasswordDto) {
        return userService.resetPassword(resetPasswordDto);
    }

    @PostMapping("/language")
    public R syncLanguage(@RequestBody Map<String, String> params) {
        String language = params.get("language");
        if (language == null || !java.util.Set.of("zh-CN", "zh-TW", "en").contains(language)) {
            return R.err("不支持的通知语言");
        }
        userService.update(new UpdateWrapper<User>()
                .eq("id", JwtUtil.getUserIdFromToken())
                .and(q -> q.isNull("panel_language").or().ne("panel_language", language))
                .set("panel_language", language));
        return R.ok();
    }

    @LogAnnotation
    @PostMapping("/notifySettings")
    public R updateNotifySettings(@RequestBody NotifySettingsDto notifySettingsDto) {
        return userService.updateNotifySettings(notifySettingsDto);
    }

    @LogAnnotation
    @PostMapping("/telegram/bindCode")
    public R getTelegramBindCode() {
        return userService.getTelegramBindCode();
    }

    @LogAnnotation
    @PostMapping("/telegram/unbind")
    public R unbindTelegram() {
        return userService.unbindTelegram();
    }

    @LogAnnotation
    @RequireRole
    @PostMapping("/telegram/test")
    public R testTelegramNotify() {
        return userService.sendTelegramTestMessage();
    }

}
