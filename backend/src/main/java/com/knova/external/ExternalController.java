package com.knova.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knova.auth.CurrentUser;
import com.knova.common.ApiResponse;
import org.springframework.security.core.Authentication;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 外部接入管理接口（设置页用，免登录单用户）：
 * 外部 MCP 服务器增删改 + 测试连接列工具；渠道配置读写（密钥打码）+ 模拟回调测试。
 */
@RestController
@RequestMapping("/api/external")
public class ExternalController {
    private final McpClientService mcp;
    private final ChannelConfigService channels;
    private final ChannelQaService qa;
    private final CurrentUser currentUser;
    private final ObjectMapper mapper = new ObjectMapper();

    public ExternalController(McpClientService mcp, ChannelConfigService channels, ChannelQaService qa,
                              CurrentUser currentUser) {
        this.mcp = mcp;
        this.channels = channels;
        this.qa = qa;
        this.currentUser = currentUser;
    }

    public record McpServerRequest(@NotBlank String name, @NotBlank String url,
                                   String token, Boolean enabled) {}

    @GetMapping("/mcp-servers")
    public ApiResponse<List<Map<String, Object>>> listMcp(Authentication auth) {
        return ApiResponse.ok(mcp.list(currentUser.id(auth)).stream().map(this::view).toList());
    }

    @PostMapping("/mcp-servers")
    public ApiResponse<Map<String, Object>> createMcp(@Valid @RequestBody McpServerRequest req, Authentication auth) {
        Long ownerId = currentUser.id(auth);
        Long id = mcp.create(req.name().trim(), req.url().trim(), req.token(), ownerId);
        return ApiResponse.ok(view(mcp.get(id, ownerId)));
    }

    @PutMapping("/mcp-servers/{id}")
    public ApiResponse<Map<String, Object>> updateMcp(@PathVariable Long id,
                                                      @RequestBody McpServerRequest req,
                                                      Authentication auth) {
        Long ownerId = currentUser.id(auth);
        mcp.update(id, req.name(), req.url(), req.token(), req.enabled(), ownerId);
        return ApiResponse.ok(view(mcp.get(id, ownerId)));
    }

    @DeleteMapping("/mcp-servers/{id}")
    public ApiResponse<Void> deleteMcp(@PathVariable Long id, Authentication auth) {
        mcp.delete(id, currentUser.id(auth));
        return ApiResponse.ok();
    }

    /** 测试连接：真连外部 MCP，列出工具并存库。失败返回明确原因，不假装。 */
    @PostMapping("/mcp-servers/{id}/test")
    public ApiResponse<Map<String, Object>> testMcp(@PathVariable Long id, Authentication auth) {
        McpClientService.Server server = mcp.get(id, currentUser.id(auth));
        if (server == null) return ApiResponse.error(404, "MCP 服务器不存在");
        try {
            JsonNode tools = mcp.testAndSaveTools(server);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("message", "连接成功，发现 " + tools.size() + " 个工具，聊天时模型可调用");
            out.put("tools", mapper.convertValue(tools, List.class));
            return ApiResponse.ok(out);
        } catch (Exception e) {
            return ApiResponse.ok(Map.of("ok", false,
                    "message", "连接失败：" + e.getMessage(), "tools", List.of()));
        }
    }

    private Map<String, Object> view(McpClientService.Server s) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", s.id());
        out.put("name", s.name());
        out.put("url", s.url());
        out.put("hasToken", s.token() != null && !s.token().isBlank());
        out.put("enabled", s.enabled());
        Object tools = List.of();
        if (s.toolsJson() != null && !s.toolsJson().isBlank()) {
            try { tools = mapper.readValue(s.toolsJson(), List.class); } catch (Exception ignored) { }
        }
        out.put("tools", tools);
        return out;
    }

    @GetMapping("/channels")
    public ApiResponse<List<Map<String, Object>>> listChannels(Authentication auth) {
        Long ownerId = currentUser.id(auth);
        return ApiResponse.ok(ChannelConfigService.CHANNELS.stream()
                .map(ch -> channels.view(ch, ownerId)).toList());
    }

    public record ChannelSaveRequest(Map<String, Object> config, Boolean enabled) {}

    @PutMapping("/channels/{channel}")
    public ApiResponse<Map<String, Object>> saveChannel(@PathVariable String channel,
                                                        @RequestBody ChannelSaveRequest req,
                                                        Authentication auth) throws Exception {
        if (!ChannelConfigService.CHANNELS.contains(channel)) {
            return ApiResponse.error(400, "未知渠道：" + channel);
        }
        Long ownerId = currentUser.id(auth);
        channels.save(channel, req.config(), req.enabled(), ownerId);
        return ApiResponse.ok(channels.view(channel, ownerId));
    }

    public record SimulateRequest(@NotBlank String question) {}

    /**
     * 模拟回调测试：不经平台，直接用该渠道的回复逻辑跑一遍知识库问答，
     * 验证「收到消息 → 问答 → 回复文本」链路。真连通还需平台凭证 + 公网 HTTPS 回调。
     */
    @PostMapping("/channels/{channel}/simulate")
    public ApiResponse<Map<String, Object>> simulate(@PathVariable String channel,
                                                     @Valid @RequestBody SimulateRequest req) {
        if (!ChannelConfigService.CHANNELS.contains(channel)) {
            return ApiResponse.error(400, "未知渠道：" + channel);
        }
        try {
            ChannelQaService.Answer answer = qa.ask(req.question(), null);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("channel", channel);
            out.put("question", req.question());
            out.put("reply", answer.text());
            out.put("hit", answer.hit());
            out.put("note", "模拟回调：回复逻辑已跑通。真连通需在平台后台填回调地址（公网域名+HTTPS）并填好凭证。");
            return ApiResponse.ok(out);
        } catch (Exception e) {
            return ApiResponse.error(500, "问答失败：" + e.getMessage());
        }
    }
}
