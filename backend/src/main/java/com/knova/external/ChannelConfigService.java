package com.knova.external;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 渠道配置（飞书/钉钉/企业微信/微信公众号）：凭证存 channel_configs.config JSONB，
 * 只在服务端用；下发前端时密钥类字段打码（hasXxx=true、值留空），保存时留空表示不改。
 */
@Service
public class ChannelConfigService {
    public static final List<String> CHANNELS = List.of("feishu", "dingtalk", "wecom", "wechat");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();

    public ChannelConfigService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Object> raw(String channel) { return raw(channel, null); }

    /** ownerId 为空 = 原管理员空间（平台回调无 token，走他的渠道配置）。 */
    public Map<String, Object> raw(String channel, Long ownerId) {
        List<String> rows = jdbc.query(
                "SELECT config::text FROM channel_configs WHERE channel=? AND owner_id=" + ownerExpr(ownerId),
                (rs, i) -> rs.getString(1), channel);
        if (rows.isEmpty() || rows.get(0) == null) return new LinkedHashMap<>();
        try {
            return mapper.readValue(rows.get(0), new TypeReference<>() { });
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    public boolean enabled(String channel) { return enabled(channel, null); }

    public boolean enabled(String channel, Long ownerId) {
        List<Boolean> rows = jdbc.query(
                "SELECT enabled FROM channel_configs WHERE channel=? AND owner_id=" + ownerExpr(ownerId),
                (rs, i) -> rs.getBoolean(1), channel);
        return !rows.isEmpty() && Boolean.TRUE.equals(rows.get(0));
    }

    /** 前端视图：密钥打码。 */
    public Map<String, Object> view(String channel, Long ownerId) {
        Map<String, Object> cfg = raw(channel, ownerId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("channel", channel);
        out.put("enabled", enabled(channel, ownerId));
        Map<String, Object> masked = new LinkedHashMap<>();
        cfg.forEach((k, v) -> {
            if (isSecret(k)) {
                masked.put(k, "");
                masked.put("has" + capitalize(k), v != null && !String.valueOf(v).isBlank());
            } else {
                masked.put(k, v);
            }
        });
        out.put("config", masked);
        return out;
    }

    public void save(String channel, Map<String, Object> incoming, Boolean enabled, Long ownerId) throws Exception {
        Map<String, Object> merged = raw(channel, ownerId);
        if (incoming != null) {
            incoming.forEach((k, v) -> {
                if (k.startsWith("has")) return;
                String s = v == null ? "" : String.valueOf(v).trim();
                if (isSecret(k) && s.isBlank()) return; // 密钥留空 = 不修改
                merged.put(k, s);
            });
        }
        boolean en = enabled != null ? enabled : enabled(channel, ownerId);
        jdbc.update("INSERT INTO channel_configs(channel, config, enabled, updated_at, owner_id) VALUES (?,?::jsonb,?,now(),?) "
                        + "ON CONFLICT (owner_id, channel) DO UPDATE SET config=EXCLUDED.config, enabled=EXCLUDED.enabled, updated_at=now()",
                channel, mapper.writeValueAsString(merged), en, ownerId);
    }

    public String get(String channel, String key) {
        Object v = raw(channel).get(key);
        return v == null ? null : String.valueOf(v);
    }

    private String ownerExpr(Long ownerId) {
        return ownerId == null ? "(SELECT MIN(id) FROM users)" : String.valueOf(ownerId.longValue());
    }

    static boolean isSecret(String key) {
        String k = key.toLowerCase();
        return k.contains("secret") || k.contains("token") || k.contains("aeskey") || k.contains("password");
    }

    private String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
