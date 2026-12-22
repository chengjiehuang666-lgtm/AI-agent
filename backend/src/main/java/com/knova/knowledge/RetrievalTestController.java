package com.knova.knowledge;

import com.knova.chat.RetrievalService;
import com.knova.common.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 知识检索测试：输入问题，直接看混合检索命中哪些分片、分数多少（调参/验效果用）。
 * 返回 FAQ 匹配情况 + 候选分片 + rerank 后保留分片。
 */
@RestController
@RequestMapping("/api/retrieval-test")
public class RetrievalTestController {
    private final RetrievalService retrieval;
    public RetrievalTestController(RetrievalService retrieval) { this.retrieval = retrieval; }

    public record TestRequest(@NotBlank String question, List<Long> knowledgeBaseIds) {}

    @PostMapping
    public ApiResponse<Map<String, Object>> test(@Valid @RequestBody TestRequest req) {
        var faq = retrieval.matchFaq(req.question());
        float[] vector = retrieval.embedQuestion(req.question());
        List<RetrievalService.Hit> candidates =
                retrieval.hybridSearch(req.question(), vector, req.knowledgeBaseIds(), 20);
        List<RetrievalService.Hit> kept = retrieval.rerank(candidates, 5);
        return ApiResponse.ok(Map.of(
                "question", req.question(),
                "faq", faq.map(f -> Map.of("question", f.question(), "answer", f.answer(),
                        "similarity", round(f.similarity()),
                        "matched", f.similarity() >= 0.45)).orElse(Map.of("matched", false)),
                "candidates", candidates.stream().map(this::view).toList(),
                "kept", kept.stream().map(this::view).toList()));
    }

    private Map<String, Object> view(RetrievalService.Hit h) {
        return Map.of("chunkId", h.chunkId(), "documentName", h.documentName(),
                "chunkIndex", h.chunkIndex(), "score", round(h.score()),
                "rrfScore", round(h.rrfScore()), "content", h.content());
    }

    private double round(double v) { return Math.round(v * 10000) / 10000.0; }
}
