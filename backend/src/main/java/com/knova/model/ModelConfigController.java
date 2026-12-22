package com.knova.model;

import com.knova.auth.CurrentUser;
import com.knova.common.ApiResponse;
import com.knova.chat.ChatModelClient;
import com.knova.common.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 模型配置接口骨架（管理员）：GET 列表 / PUT 保存（有 id 更新、无 id 新增）。
 * 安全红线：apiKey 只进不出——请求可带，响应只给 hasApiKey 布尔，永不回显 Key 本身。
 * POST /api/model-configs/test 真连接测试（OpenAI 兼容协议，官方/中转站/本地模型通用）。
 */
@RestController
@RequestMapping("/api/model-configs")
@PreAuthorize("hasRole('ADMIN')")
public class ModelConfigController {
    private final ModelConfigMapper mapper;
    private final ChatModelClient chatClient;
    private final CurrentUser currentUser;

    public ModelConfigController(ModelConfigMapper mapper, ChatModelClient chatClient,
                                 CurrentUser currentUser) {
        this.mapper = mapper;
        this.chatClient = chatClient;
        this.currentUser = currentUser;
    }

    /** 响应视图：故意不含 apiKey 字段。 */
    public record ModelConfigView(Long id, String type, String provider, String modelName,
                                  String baseUrl, Double temperature, Boolean enabled,
                                  boolean hasApiKey) {
        static ModelConfigView of(ModelConfig c) {
            return new ModelConfigView(c.getId(), c.getType(), c.getProvider(), c.getModelName(),
                    c.getBaseUrl(), c.getTemperature(), c.getEnabled(),
                    c.getApiKey() != null && !c.getApiKey().isBlank());
        }
    }

    public record SaveRequest(Long id,
                              @NotBlank String type,
                              String provider,
                              @NotBlank String modelName,
                              String baseUrl,
                              String apiKey,
                              Double temperature,
                              Boolean enabled) {
    }

    public record TestRequest(Long id, String baseUrl, String apiKey,
                              @NotBlank String modelName) {
    }

    public record TestView(boolean ok, String message, long latencyMs) {
    }

    /**
     * 真测试：用表单当前填的地址/Key/模型名发最小请求。
     * apiKey 留空时用服务端已保存的 Key（前端不回显 Key，也能测已保存配置）；
     * 本地模型无 Key 也可测。结果含成功/失败原因。
     */
    @PostMapping("/test")
    public ApiResponse<TestView> test(@Valid @RequestBody TestRequest req, Authentication auth) {
        String baseUrl = req.baseUrl();
        String apiKey = req.apiKey();
        if ((baseUrl == null || baseUrl.isBlank()) || apiKey == null || apiKey.isBlank()) {
            Long ownerId = currentUser.id(auth);
            ModelConfig saved = req.id() != null ? mapper.selectById(req.id()) : null;
            if (saved != null && !java.util.Objects.equals(saved.getOwnerId(), ownerId)) saved = null;
            if (saved == null) {
                saved = mapper.selectList(null).stream()
                        .filter(c -> "CHAT".equals(c.getType())
                                && java.util.Objects.equals(c.getOwnerId(), ownerId))
                        .findFirst().orElse(null);
            }
            if (saved != null) {
                if (baseUrl == null || baseUrl.isBlank()) baseUrl = saved.getBaseUrl();
                if (apiKey == null || apiKey.isBlank()) apiKey = saved.getApiKey();
            }
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            return ApiResponse.ok(new TestView(false, "请先填写接口地址 Base URL", 0));
        }
        ChatModelClient.TestResult r = chatClient.test(baseUrl.trim(),
                apiKey == null ? "" : apiKey.trim(), req.modelName().trim());
        return ApiResponse.ok(new TestView(r.ok(), r.message(), r.latencyMs()));
    }

    @GetMapping
    public ApiResponse<List<ModelConfigView>> list(Authentication auth) {
        Long ownerId = currentUser.id(auth);
        return ApiResponse.ok(mapper.selectList(null).stream()
                .filter(c -> java.util.Objects.equals(c.getOwnerId(), ownerId))
                .map(ModelConfigView::of).toList());
    }

    @PutMapping
    public ApiResponse<ModelConfigView> save(@Valid @RequestBody SaveRequest req, Authentication auth) {
        ModelConfig c;
        if (req.id() != null) {
            c = mapper.selectById(req.id());
            if (c == null || !java.util.Objects.equals(c.getOwnerId(), currentUser.id(auth)))
                throw new BizException(404, "模型配置不存在");
        } else {
            c = new ModelConfig();
        }
        c.setOwnerId(currentUser.id(auth));
        c.setType(req.type());
        c.setProvider(req.provider());
        c.setModelName(req.modelName());
        c.setBaseUrl(req.baseUrl());
        // apiKey 传空表示不修改已有 Key，避免前端回显不了 Key 时保存把 Key 清掉
        if (req.apiKey() != null && !req.apiKey().isBlank()) {
            c.setApiKey(req.apiKey());
        }
        c.setTemperature(req.temperature());
        c.setEnabled(Boolean.TRUE.equals(req.enabled()));
        if (c.getId() == null) {
            mapper.insert(c);
        } else {
            mapper.updateById(c);
        }
        return ApiResponse.ok(ModelConfigView.of(c));
    }
}
