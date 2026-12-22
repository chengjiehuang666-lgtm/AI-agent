package com.knova.document;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.auth.CurrentUser;
import com.knova.common.ApiResponse;
import com.knova.common.BizException;
import com.knova.knowledge.KnowledgeBaseMapper;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/**
 * 文档接口（管理员）：上传（落盘后异步处理）、列表（含处理状态）、删除（先删分片退出检索）。
 */
@RestController
@RequestMapping("/api/documents")
@PreAuthorize("hasRole('ADMIN')")
public class DocumentController {
    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final KnowledgeBaseMapper kbMapper;
    private final FileStorage fileStorage;
    private final DocumentProcessor processor;
    private final CurrentUser currentUser;

    public DocumentController(DocumentMapper documentMapper,
                              DocumentChunkMapper chunkMapper,
                              KnowledgeBaseMapper kbMapper,
                              FileStorage fileStorage,
                              DocumentProcessor processor,
                              CurrentUser currentUser) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.kbMapper = kbMapper;
        this.fileStorage = fileStorage;
        this.processor = processor;
        this.currentUser = currentUser;
    }

    private boolean ownsKb(Long kbId, Authentication auth) {
        var kb = kbMapper.selectById(kbId);
        return kb != null && java.util.Objects.equals(kb.getCreatedBy(), currentUser.id(auth));
    }

    @PostMapping("/upload")
    public ApiResponse<Document> upload(@RequestParam Long knowledgeBaseId,
                                        @RequestParam MultipartFile file,
                                        Authentication auth) throws IOException {
        if (file.isEmpty()) {
            throw new BizException("文件为空");
        }
        if (!ownsKb(knowledgeBaseId, auth)) {
            throw new BizException(404, "知识库不存在");
        }
        Path saved = fileStorage.save(file);
        Document doc = new Document();
        doc.setKnowledgeBaseId(knowledgeBaseId);
        doc.setFileName(file.getOriginalFilename());
        doc.setFilePath(saved.toString());
        doc.setFileSize(file.getSize());
        doc.setContentType(file.getContentType());
        doc.setStatus("PENDING");
        doc.setChunkCount(0);
        doc.setVersion(1);
        doc.setCreatedBy(currentUser.id(auth));
        documentMapper.insert(doc);
        processor.process(doc.getId()); // 异步：解析→分片→向量化→入库
        return ApiResponse.ok(doc);
    }

    @GetMapping
    public ApiResponse<List<Document>> list(@RequestParam(required = false) Long knowledgeBaseId,
                                            Authentication auth) {
        // 含 charCount（分片字数求和），供知识库页表格「字符数」列；只看自己空间的
        return ApiResponse.ok(documentMapper.listWithCharCount(knowledgeBaseId, currentUser.id(auth)));
    }

    /** 分片预览（管理员）：某文档全部分片，按序号，含字数与正文。 */
    @GetMapping("/{id}/chunks")
    public ApiResponse<List<DocumentChunkMapper.ChunkView>> chunks(@PathVariable Long id,
                                                                    Authentication auth) {
        Document doc = documentMapper.selectById(id);
        if (doc == null || !ownsKb(doc.getKnowledgeBaseId(), auth)) {
            throw new BizException(404, "文档不存在");
        }
        return ApiResponse.ok(chunkMapper.listByDocumentId(id));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ApiResponse<Void> delete(@PathVariable Long id, Authentication auth) {
        Document doc = documentMapper.selectById(id);
        if (doc == null || !ownsKb(doc.getKnowledgeBaseId(), auth)) {
            throw new BizException(404, "文档不存在");
        }
        chunkMapper.deleteByDocumentId(id); // 先删分片/向量，立即退出检索范围
        documentMapper.deleteById(id);
        fileStorage.deleteQuietly(doc.getFilePath());
        return ApiResponse.ok();
    }
}
