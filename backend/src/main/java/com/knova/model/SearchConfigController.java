package com.knova.model;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.auth.CurrentUser;
import com.knova.common.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 联网搜索配置状态（登录用户可查）：告诉前端走哪条通道（free 免费免 Key / tavily），
 * 不回显 Key 本身。保存仍走管理员接口 PUT /api/model-configs（type=SEARCH）。
 */
@RestController
@RequestMapping("/api/search-config")
public class SearchConfigController {
    private final ModelConfigMapper mapper;
    private final CurrentUser currentUser;

    public SearchConfigController(ModelConfigMapper mapper, CurrentUser currentUser) {
        this.mapper = mapper;
        this.currentUser = currentUser;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status(Authentication auth) {
        List<ModelConfig> list = mapper.selectList(new LambdaQueryWrapper<ModelConfig>()
                .eq(ModelConfig::getType, "SEARCH")
                .eq(ModelConfig::getOwnerId, currentUser.id(auth))
                .orderByDesc(ModelConfig::getEnabled)
                .orderByDesc(ModelConfig::getUpdatedAt));
        boolean hasKey = !list.isEmpty()
                && list.get(0).getApiKey() != null && !list.get(0).getApiKey().isBlank();
        // configured 恒 true：没填 Key 时走免费免 Key 通道，开关可直接开。
        return ApiResponse.ok(Map.of("configured", true,
                "mode", hasKey ? "tavily" : "free"));
    }
}
