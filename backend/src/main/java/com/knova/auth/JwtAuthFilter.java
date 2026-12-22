package com.knova.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/**
 * 单用户免登录模式（chengjie 2026-12-22 明确要求：什么都不要登录）。
 *
 * <p>带有效 JWT 时照旧按 token 身份走；没有 token / token 无效时，
 * 自动挂上「默认用户」身份——数据库里最早注册的那个账号（他的管理员账号），
 * 这样已有知识库文档、对话模型配置、历史会话全部继续归他、继续可用，
 * 账号表和数据一行不动。库里一个用户都没有时才建一个默认管理员兜底。
 *
 * <p>安全边界：免登录后任何人打开网址都能聊天、改模型配置、增删知识库文档。
 * 这是单机演示取舍；正式对外前需加域名 HTTPS + 访问控制（如反代 Basic Auth / IP 白名单）。
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {
    private final JwtUtil jwtUtil;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private volatile String defaultUsername;

    public JwtAuthFilter(JwtUtil jwtUtil, UserMapper userMapper, PasswordEncoder passwordEncoder) {
        this.jwtUtil = jwtUtil;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String username = null;
        String role = "ADMIN";
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            try {
                Claims claims = jwtUtil.parse(header.substring(7));
                username = claims.getSubject();
                String r = claims.get("role", String.class);
                role = r == null ? "USER" : r;
            } catch (Exception ignored) {
                // Token 无效/过期：落到默认用户，不再拦人
            }
        }
        if (username == null) {
            username = defaultUsername();
            role = "ADMIN";
        }
        var auth = new UsernamePasswordAuthenticationToken(
                username, null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        SecurityContextHolder.getContext().setAuthentication(auth);
        chain.doFilter(request, response);
    }

    /** 默认用户 = 最早注册的账号；没有就建一个（随机密码，不对外暴露）。结果缓存。 */
    private String defaultUsername() {
        String cached = defaultUsername;
        if (cached != null) return cached;
        synchronized (this) {
            if (defaultUsername != null) return defaultUsername;
            User first = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .orderByAsc(User::getId).last("LIMIT 1"));
            if (first == null) {
                first = new User();
                first.setUsername("owner");
                first.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
                first.setRole("ADMIN");
                userMapper.insert(first);
            }
            defaultUsername = first.getUsername();
            return defaultUsername;
        }
    }
}
