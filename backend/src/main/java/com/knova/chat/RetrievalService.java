package com.knova.chat;

import com.knova.document.DocumentChunkMapper;
import com.knova.document.EmbeddingClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 混合检索：向量（pgvector 余弦）+ 全文（pg_trgm 三元组相似度，中文友好、无需分词插件），
 * 两路各召回 Top20，用 RRF（倒数排名融合，k=60）合并排序。
 * rerank 为轻量实现：按融合分排序后做分数阈值过滤 + 同文档去重，保留 Top5。
 * （真 rerank 模型如 bge-reranker 需额外内存，4GB 服务器先不部署，接口形状不变。）
 */
@Service
public class RetrievalService {
    private final JdbcTemplate jdbc;
    private final EmbeddingClient embeddingClient;

    public RetrievalService(JdbcTemplate jdbc, EmbeddingClient embeddingClient) {
        this.jdbc = jdbc;
        this.embeddingClient = embeddingClient;
    }

    public record Hit(long chunkId, long documentId, long knowledgeBaseId, String documentName,
                      int chunkIndex, String content, String source, double score, double rrfScore) {}

    public record FaqHit(long id, String question, String answer, double similarity) {}

    /** 问题向量化（bge-small-zh 本地服务，512 维）。 */
    public float[] embedQuestion(String question) {
        return embeddingClient.embed(List.of(question)).get(0);
    }

    /** FAQ 优先匹配：三元组相似度最高的一条，调用方按阈值判断是否命中。 */
    public Optional<FaqHit> matchFaq(String question) { return matchFaq(question, null); }

    /** ownerId 为空 = 原管理员空间（渠道回调）；否则只匹配该空间知识库的 FAQ。 */
    public Optional<FaqHit> matchFaq(String question, Long ownerId) {
        List<FaqHit> rows = jdbc.query(
                "SELECT f.id, f.question, f.answer, similarity(f.question, ?) AS sim FROM faqs f " +
                "LEFT JOIN knowledge_bases kb ON kb.id = f.knowledge_base_id " +
                "WHERE f.enabled = true AND kb.created_by = " + ownerExpr(ownerId) +
                " ORDER BY sim DESC LIMIT 1",
                (rs, i) -> new FaqHit(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getDouble(4)),
                question);
        return rows.stream().findFirst();
    }

    private String ownerExpr(Long ownerId) {
        return ownerId == null ? "(SELECT MIN(id) FROM users)" : String.valueOf(ownerId.longValue());
    }

    /** 混合检索 + RRF 融合，返回融合排序后的候选（未做阈值过滤）。 */
    public List<Hit> hybridSearch(String question, float[] vector, List<Long> kbIds, int topK) {
        return hybridSearch(question, vector, kbIds, topK, null);
    }

    /** 空间隔离版：只检索 ownerId 空间知识库的分片（null=原管理员，渠道回调用）。 */
    public List<Hit> hybridSearch(String question, float[] vector, List<Long> kbIds, int topK, Long ownerId) {
        String vec = DocumentChunkMapper.toVectorLiteral(vector);
        String kbFilter = (kbIds == null || kbIds.isEmpty()) ? ""
                : " AND c.knowledge_base_id IN (" + joinIds(kbIds) + ") ";
        // 向量路：1 - 余弦距离 = 余弦相似度
        List<Hit> byVector = jdbc.query(
                "SELECT c.id, c.document_id, c.knowledge_base_id, d.file_name, c.chunk_index, c.content, c.source, " +
                "1 - (c.embedding <=> ?::vector) AS score FROM document_chunks c " +
                "JOIN documents d ON d.id = c.document_id " +
                "JOIN knowledge_bases kb ON kb.id = c.knowledge_base_id AND kb.created_by = " + ownerExpr(ownerId) +
                " WHERE c.embedding IS NOT NULL " + kbFilter +
                "ORDER BY c.embedding <=> ?::vector LIMIT 20",
                (rs, i) -> mapHit(rs), vec, vec);
        // 全文路：三元组相似度（关键词/短语命中时补向量路的短板）
        List<Hit> byText = jdbc.query(
                "SELECT c.id, c.document_id, c.knowledge_base_id, d.file_name, c.chunk_index, c.content, c.source, " +
                "similarity(c.content, ?) AS score FROM document_chunks c " +
                "JOIN documents d ON d.id = c.document_id " +
                "JOIN knowledge_bases kb ON kb.id = c.knowledge_base_id AND kb.created_by = " + ownerExpr(ownerId) +
                " WHERE similarity(c.content, ?) > 0.05 " + kbFilter +
                "ORDER BY score DESC LIMIT 20",
                (rs, i) -> mapHit(rs), question, question);
        // RRF 融合：score = Σ 1/(60+rank)，两路都命中的分片排名自然靠前
        Map<Long, Hit> merged = new LinkedHashMap<>();
        Map<Long, Double> rrf = new HashMap<>();
        addRrf(byVector, merged, rrf);
        addRrf(byText, merged, rrf);
        List<Hit> result = new ArrayList<>();
        merged.values().stream()
                .sorted(Comparator.comparingDouble((Hit h) -> rrf.get(h.chunkId())).reversed())
                .limit(topK)
                .forEach(h -> result.add(new Hit(h.chunkId(), h.documentId(), h.knowledgeBaseId(),
                        h.documentName(), h.chunkIndex(), h.content(), h.source(), h.score(),
                        rrf.get(h.chunkId()))));
        return result;
    }

    /** 轻量 rerank：融合序基础上过滤低分（向量相似度 < 0.45（bge-small 相似度整体偏高，实测相关 0.62 / 不相关 0.41） 视为不相关）、同文档最多留 2 片。 */
    public List<Hit> rerank(List<Hit> candidates, int keep) {
        List<Hit> kept = new ArrayList<>();
        Map<Long, Integer> perDoc = new HashMap<>();
        for (Hit h : candidates) {
            if (h.score() < 0.45) continue;
            if (perDoc.merge(h.documentId(), 1, Integer::sum) > 2) continue;
            kept.add(h);
            if (kept.size() >= keep) break;
        }
        return kept;
    }

    private void addRrf(List<Hit> list, Map<Long, Hit> merged, Map<Long, Double> rrf) {
        for (int i = 0; i < list.size(); i++) {
            Hit h = list.get(i);
            merged.putIfAbsent(h.chunkId(), h);
            rrf.merge(h.chunkId(), 1.0 / (60 + i + 1), Double::sum);
        }
    }

    private Hit mapHit(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Hit(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4),
                rs.getInt(5), rs.getString(6), rs.getString(7), rs.getDouble(8), 0);
    }

    private String joinIds(List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id.longValue());
        }
        return sb.toString();
    }
}
