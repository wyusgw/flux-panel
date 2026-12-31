package com.admin.common.utils;

import cn.hutool.http.HttpUtil;
import com.admin.entity.ViteConfig;
import com.admin.service.ViteConfigService;
import com.alibaba.fastjson.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * 登录验证码类型判定与第三方令牌的服务端校验。
 */
@Slf4j
public final class CaptchaProviderUtil {

    /** 验证码未开启 */
    public static final int MODE_NONE = 0;
    /** 自带验证码（滑块、点选、旋转、拼图） */
    public static final int MODE_BUILT_IN = 1;
    /** Google reCAPTCHA */
    public static final int MODE_GOOGLE = 2;
    /** Cloudflare Turnstile */
    public static final int MODE_CLOUDFLARE = 3;
    public static final int MODE_HCAPTCHA = 4;

    private enum Provider {
        GOOGLE(MODE_GOOGLE, "https://www.google.com/recaptcha/api/siteverify"),
        CLOUDFLARE(MODE_CLOUDFLARE, "https://challenges.cloudflare.com/turnstile/v0/siteverify"),
        HCAPTCHA(MODE_HCAPTCHA, "https://api.hcaptcha.com/siteverify");

        final int mode;
        final String url;
        final String prefix;

        Provider(int mode, String url) {
            this.mode = mode;
            this.url = url;
            this.prefix = "captcha_" + name().toLowerCase(java.util.Locale.ROOT) + "_";
        }
    }

    private static final int VERIFY_TIMEOUT_MS = 8000;

    private CaptchaProviderUtil() {
    }

    private static String configValue(ViteConfigService service, String name) {
        ViteConfig config = service.getOne(new QueryWrapper<ViteConfig>().eq("name", name));
        return config == null || config.getValue() == null ? "" : config.getValue().trim();
    }

    /**
     * 当前登录应使用的验证方式。第三方站点密钥或服务端密钥没填全时，
     * 退回内置验证码，避免因为配置不完整把所有人（包括管理员）都挡在登录页外
     */
    public static int resolveMode(ViteConfigService service) {
        if (!Objects.equals(configValue(service, "captcha_enabled"), "true")) {
            return MODE_NONE;
        }
        String selected = configValue(service, "captcha_provider");
        for (Provider provider : Provider.values()) {
            if (provider.name().equals(selected)
                    && !configValue(service, provider.prefix + "site_key").isEmpty()
                    && !configValue(service, provider.prefix + "secret_key").isEmpty()) {
                return provider.mode;
            }
        }
        return MODE_BUILT_IN;
    }

    /** 向服务商校验前端拿到的令牌，成功返回 true；网络异常、服务商拒绝一律视为失败 */
    public static boolean verifyToken(ViteConfigService service, int mode, String token, String remoteIp) {
        return verifyToken(service, mode, token, remoteIp, (url, form) -> HttpUtil.post(url, form, VERIFY_TIMEOUT_MS));
    }

    static boolean verifyToken(ViteConfigService service, int mode, String token, String remoteIp,
                               BiFunction<String, Map<String, Object>, String> post) {
        if (token == null || token.trim().isEmpty()) {
            return false;
        }
        Provider provider = null;
        for (Provider candidate : Provider.values()) {
            if (candidate.mode == mode) {
                provider = candidate;
                break;
            }
        }
        if (provider == null) return false;
        try {
            Map<String, Object> params = new HashMap<>();
            String secret = configValue(service, provider.prefix + "secret_key");
            if (secret.isEmpty()) return false;
            params.put("secret", secret);
            params.put("response", token.trim());
            if (provider == Provider.HCAPTCHA) {
                String siteKey = configValue(service, provider.prefix + "site_key");
                if (siteKey.isEmpty()) return false;
                params.put("sitekey", siteKey);
            }
            if (remoteIp != null && !remoteIp.isEmpty()) {
                params.put("remoteip", remoteIp);
            }
            String body = post.apply(provider.url, params);
            JSONObject result = JSONObject.parseObject(body);
            boolean success = result != null && Boolean.TRUE.equals(result.get("success"));
            if (!success) {
                log.info("{} 验证码校验未通过", provider);
            }
            return success;
        } catch (Exception e) {
            log.warn("{} 验证码校验请求失败: {}", provider, e.getClass().getSimpleName());
            return false;
        }
    }
}
