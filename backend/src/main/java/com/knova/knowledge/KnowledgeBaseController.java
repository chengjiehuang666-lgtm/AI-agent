package com.knova.knowledge;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.common.ApiResponse;
import com.knova.common.BizException;
import com.knova.document.DocumentChunkMapper;
import com.knova.document.DocumentMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 知识库 CRUD：列表登录可见，新建/删除仅管理员（方案 §7）。 */
@RestController
@RequestMapping("/api/knowledge-bases")
public class KnowledgeBaseController {
    private final KnowledgeBaseMapper kbMapper;
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;

    public KnowledgeBaseController(KnowledgeBaseMapper kbMapper,
                                   DocumentMapper documentMapper,
                                   DocumentChunkMapper chunkMapper) {
        this.kbMapper = kbMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
    }

    public record CreateRequest(@NotBlank @Size(max = 128) String name,
                                @Size(max = 512) String description) {
    }

    @GetMapping
    public ApiResponse<List<KnowledgeBase>> list() {
        return ApiResponse.ok(kbMapper.selectList(
                new LambdaQueryWrapper<KnowledgeBase>().orderByDesc(KnowledgeBase::getCreatedAt)));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<KnowledgeBase> create(@Valid @RequestBody CreateRequest req) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setName(req.name());
        kb.setDescription(req.description());
        kbMapper.insert(kb);
        return ApiResponse.ok(kb);
    }

    /** 删除知识库：先删分片（退出检索），再删文档记录，最后删库。 */
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ApiResponse<Void> delete(@PathVariable Long id) {
        if (kbMapper.selectById(id) == null) {
            throw new BizException(404, "知识库不存在");
        }
        chunkMapper.deleteByKnowledgeBaseId(id);
        documentMapper.deleteByKnowledgeBaseId(id);
        kbMapper.deleteById(id);
        return ApiResponse.ok();
    }
}
