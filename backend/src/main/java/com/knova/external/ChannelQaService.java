package com.knova.external;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.chat.ChatModelClient;
import com.knova.chat.RetrievalService;
import com.knova.model.ModelConfig;
import com.knova.model.ModelConfigMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 渠道问答服务：飞书/钉钉/企业微信/微信公众号回调共用同一条知识库链路
 * （FAQ 优先 → 向量+全文混合检索 RRF → rerank → 拼提示词 → 对话模型生成 → 引用）。
 * 与网页聊天 POST /api/chat 同源逻辑，区别是不建会话、不发阶段事件；
 * 答不上明确说知识库没有，绝不编造；对话模型没配 Key 时抛明确异常。
 */
@Service
public class ChannelQaService {
    private final RetrievalService retrieval;
    private final ChatModelClient chatModel;
    private final ModelConfigMapper modelConfigMapper;

    public ChannelQaService(RetrievalService retrieval, ChatModelClient chatModel,
                              ModelConfigMapper modelConfigMapper) {
        this.retrieval = retrieval;
        this.chatModel = chatModel;
        this.modelConfigMapper = modelConfigMapper;
    }

    public record Answer(String text, List<Map<String, Object>> citations,
                         boolean hit, String modelName) {}

    /** 只检索不生成：返回 rerank 后的分片。 */
    public List<RetrievalService.Hit> search(String query, int topK) {
        float[] vector = retrieval.embedQuestion(query);
        List<RetrievalService.Hit> candidates = retrieval.hybridSearch(query, vector, null, 20);
        return retrieval.rerank(candidates, Math.max(1, Math.min(topK, 10)));
    }

    /** 完整问答。onToken 非空时逐段回调（流式接口用），返回完整回答+引用。 */
    public Answer ask(String question, Consumer<String> onToken) throws Exception {
        Optional<RetrievalService.FaqHit> faq = retrieval.matchFaq(question);
        if (faq.isPresent() && faq.get().similarity() >= 0.45) {
            if (onToken != null) onToken.accept(faq.get().answer());
            return new Answer(faq.get().answer(),
                    List.of(Map.of("source", "faq", "question", faq.get().question())),
                    true, null);
        }
        List<RetrievalService.Hit> hits = search(question, 5);
        if (hits.isEmpty()) {
            String text = "抱歉，知识库里没有找到能确认这个问题的资料。您可以换个问法，或补充相关文档到知识库后再问。";
            if (onToken != null) onToken.accept(text);
            return new Answer(text, List.of(), false, null);
        }
        ModelConfig cfg = chatConfig();
        if (cfg == null || cfg.getApiKey() == null || cfg.getApiKey().isBlank()
                || cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            throw new IllegalStateException("对话模型尚未配置 API Key，请先在 Knova 设置页填写接口地址/Key/模型名");
        }
        StringBuilder prompt = new StringBuilder("知识库片段：\n");
        for (int i = 0; i < hits.size(); i++) {
            prompt.append("[").append(i + 1).append("] 《").append(hits.get(i).documentName())
                    .append("》 ").append(hits.get(i).content()).append("\n");
        }
        prompt.append("\n用户问题：").append(question);
        String answer = chatModel.stream(cfg, List.of(
                new ChatModelClient.ChatMessage("system",
                        "你是企业智能客服。只根据提供的知识库片段回答，片段里没有的不要编造；"
                                + "回答简洁，并在句末用 [1][2] 标注引用编号。"),
                new ChatModelClient.ChatMessage("user", prompt.toString())),
                token -> { if (onToken != null) onToken.accept(token); });
        List<Map<String, Object>> citations = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            RetrievalService.Hit h = hits.get(i);
            citations.add(Map.of("index", i + 1, "source", "knowledge",
                    "documentName", h.documentName(), "chunkIndex", h.chunkIndex(),
                    "score", Math.round(h.score() * 10000) / 10000.0));
        }
        return new Answer(answer, citations, true, cfg.getModelName());
    }

    private ModelConfig chatConfig() {
        List<ModelConfig> list = modelConfigMapper.selectList(
                new LambdaQueryWrapper<ModelConfig>()
                        .eq(ModelConfig::getType, "CHAT")
                        .apply("owner_id = (SELECT MIN(id) FROM users)")
                        .orderByDesc(ModelConfig::getEnabled)
                        .orderByDesc(ModelConfig::getUpdatedAt));
        return list.isEmpty() ? null : list.get(0);
    }
}
