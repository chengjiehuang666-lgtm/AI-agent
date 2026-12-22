package com.knova.knowledge;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.common.ApiResponse;
import com.knova.common.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** FAQ 管理：列表登录可见，增删改仅管理员。问答时 FAQ 优先匹配（见 ChatController）。 */
@RestController
@RequestMapping("/api/faqs")
public class FaqController {
    private final FaqMapper mapper;
    public FaqController(FaqMapper mapper) { this.mapper = mapper; }

    public record FaqRequest(Long knowledgeBaseId, @NotBlank String question,
                             @NotBlank String answer, Boolean enabled) {}

    @GetMapping
    public ApiResponse<List<Faq>> list() {
        return ApiResponse.ok(mapper.selectList(
                new LambdaQueryWrapper<Faq>().orderByDesc(Faq::getCreatedAt)));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<Faq> create(@Valid @RequestBody FaqRequest req) {
        Faq f = new Faq();
        apply(f, req);
        mapper.insert(f);
        return ApiResponse.ok(f);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<Faq> update(@PathVariable Long id, @Valid @RequestBody FaqRequest req) {
        Faq f = mapper.selectById(id);
        if (f == null) throw new BizException(404, "FAQ 不存在");
        apply(f, req);
        mapper.updateById(f);
        return ApiResponse.ok(f);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        if (mapper.selectById(id) == null) throw new BizException(404, "FAQ 不存在");
        mapper.deleteById(id);
        return ApiResponse.ok();
    }

    private void apply(Faq f, FaqRequest req) {
        f.setKnowledgeBaseId(req.knowledgeBaseId());
        f.setQuestion(req.question());
        f.setAnswer(req.answer());
        f.setEnabled(req.enabled() == null || req.enabled());
    }
}
