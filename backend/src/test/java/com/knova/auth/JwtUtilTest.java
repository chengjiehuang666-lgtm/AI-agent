package com.knova.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** JWT 签发/解析测试：不依赖 DB/Spring，直接构造 JwtUtil。 */
class JwtUtilTest {
    private final JwtUtil jwtUtil =
            new JwtUtil("test-secret-at-least-32-chars-long-0123456789", 24);

    private User user() {
        User u = new User();
        u.setId(42L);
        u.setUsername("chengjie");
        u.setRole("ADMIN");
        return u;
    }

    @Test
    void createAndParseRoundTrip() {
        String token = jwtUtil.createToken(user());
        Claims claims = jwtUtil.parse(token);
        assertEquals("chengjie", claims.getSubject());
        assertEquals(42, claims.get("uid", Integer.class));
        assertEquals("ADMIN", claims.get("role", String.class));
    }

    @Test
    void tamperedTokenIsRejected() {
        String token = jwtUtil.createToken(user());
        String tampered = token.substring(0, token.length() - 2) + "xx";
        assertThrows(JwtException.class, () -> jwtUtil.parse(tampered));
    }

    @Test
    void tokenSignedWithOtherSecretIsRejected() {
        JwtUtil other = new JwtUtil("another-secret-at-least-32-chars-9876543210", 24);
        String token = other.createToken(user());
        assertThrows(JwtException.class, () -> jwtUtil.parse(token));
    }
}
