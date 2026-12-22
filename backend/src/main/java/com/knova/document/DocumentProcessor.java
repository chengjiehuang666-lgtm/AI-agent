package com.knova.document;

import org.apache.tika.Tika;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 文档处理流水线（异步，Spring 线程池，暂不引入消息队列）：
 * Tika 解析文本 → TextChunker 分片 → EmbeddingClient 向量化 → 分片+向量写 document_chunks。
 * 状态流转：PENDING → PARSING → EMBEDDING → DONE，任一步失败置 FAILED 并记录原因。
 */
@Component
public class DocumentProcessor {
    private static final Logger log = LoggerFactory.getLogger(DocumentProcessor.class);
    private static final int EMBED_BATCH = 32;

    private final DocumentMapper documentMapper;
    private final DocumentChunkMapper chunkMapper;
    private final EmbeddingClient embeddingClient;
    private final TextChunker chunker = new TextChunker();
    private final Tika tika = new Tika();

    public DocumentProcessor(DocumentMapper documentMapper,
                             DocumentChunkMapper chunkMapper,
                             EmbeddingClient embeddingClient) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.embeddingClient = embeddingClient;
    }

    @Async
    public void process(Long documentId) {
        Document doc = documentMapper.selectById(documentId);
        if (doc == null) return;
        try {
            updateStatus(doc, "PARSING", null);

            String text;
            try (InputStream in = Files.newInputStream(Path.of(doc.getFilePath()))) {
                text = tika.parseToString(in); // PDF/Word/Markdown/TXT 统一解析
            }
            List<String> chunks = chunker.chunk(text);
            if (chunks.isEmpty()) {
                throw new IllegalStateException("文档未解析出文本内容");
            }

            updateStatus(doc, "EMBEDDING", null);
            // 重跑时先清旧分片，避免重复入库
            chunkMapper.deleteByDocumentId(doc.getId());
            for (int from = 0; from < chunks.size(); from += EMBED_BATCH) {
                List<String> batch = chunks.subList(from, Math.min(chunks.size(), from + EMBED_BATCH));
                List<float[]> vectors = embeddingClient.embed(batch);
                for (int i = 0; i < batch.size(); i++) {
                    chunkMapper.insertChunk(
                            doc.getId(), doc.getKnowledgeBaseId(), from + i,
                            batch.get(i), doc.getFileName(),
                            DocumentChunkMapper.toVectorLiteral(vectors.get(i)));
                }
            }

            doc.setChunkCount(chunks.size());
            updateStatus(doc, "DONE", null);
        } catch (Exception e) {
            log.error("文档处理失败 documentId={}", documentId, e);
            updateStatus(doc, "FAILED", e.getMessage());
        }
    }

    private void updateStatus(Document doc, String status, String error) {
        doc.setStatus(status);
        doc.setErrorMessage(error);
        documentMapper.updateById(doc);
    }
}
