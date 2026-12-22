package com.knova.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * 当前空间用户解析：workspace token 用户（ws_*）与原管理员账号统一走 users 表，
 * 历史/知识库/文档/模型配置/外部接入都按这个 user id 隔离。
 */
@Component
public class CurrentUser {
    private final UserMapper userMapper;

    public CurrentUser(UserMapper userMapper) {
        this.userMapper = userMapper;
    }

    public User of(Authentication auth) {
        return userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getUsername, auth.getName()));
    }

    public Long id(Authentication auth) {
        User u = of(auth);
        return u == null ? null : u.getId();
    }
}
