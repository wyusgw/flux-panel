package com.admin.common.interceptor;


import com.admin.common.exception.UnauthorizedException;
import com.admin.common.utils.JwtUtil;
import com.admin.entity.User;
import com.admin.mapper.UserMapper;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;


/**
 * JWT拦截器，验证用户是否登录
 */
public class JwtInterceptor implements HandlerInterceptor {
    public static final String AUTHENTICATED_USER = JwtInterceptor.class.getName() + ".user";

    private final UserMapper userMapper;

    public JwtInterceptor(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String token = request.getHeader("Authorization");

        if (!StringUtils.hasText(token)) {
            throw new UnauthorizedException(LoginRequiredFilter.NOT_LOGGED_IN_CODE, LoginRequiredFilter.NOT_LOGGED_IN_MSG);
        }


        if (!JwtUtil.validateToken(token)) {
            throw new UnauthorizedException("无效的token或token已过期");
        }
        User user = userMapper.selectById(JwtUtil.getUserIdFromToken(token));
        if (!JwtUtil.matchesSession(token, user)) {
            throw new UnauthorizedException("无效的token或token已过期");
        }
        request.setAttribute(AUTHENTICATED_USER, user);
        return true;
    }
}
