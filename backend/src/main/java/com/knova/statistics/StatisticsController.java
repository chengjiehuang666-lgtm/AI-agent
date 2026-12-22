package com.knova.statistics;

import com.knova.common.ApiResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 简单统计（管理员）：问答量 / 命中率 / 转人工率 / 未解决问题数，数据来自 usage_logs。 */
@RestController
@RequestMapping("/api/statistics")
@PreAuthorize("hasRole('ADMIN')")
public class StatisticsController {
    private final JdbcTemplate jdbc;
    public StatisticsController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping
    public ApiResponse<Map<String, Object>> overview() {
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT count(*) AS total, " +
                "count(*) FILTER (WHERE hit) AS hits, " +
                "count(*) FILTER (WHERE transferred) AS transferred, " +
                "coalesce(sum(prompt_tokens),0) AS prompt_tokens, " +
                "coalesce(sum(completion_tokens),0) AS completion_tokens FROM usage_logs");
        long total = ((Number) row.get("total")).longValue();
        long hits = ((Number) row.get("hits")).longValue();
        long transferred = ((Number) row.get("transferred")).longValue();
        Long openUnanswered = jdbc.queryForObject(
                "SELECT count(*) FROM unanswered_questions WHERE status='OPEN'", Long.class);
        Long conversations = jdbc.queryForObject("SELECT count(*) FROM conversations", Long.class);
        return ApiResponse.ok(Map.of(
                "totalQuestions", total,
                "hitRate", total == 0 ? 0 : Math.round(hits * 10000.0 / total) / 10000.0,
                "transferRate", total == 0 ? 0 : Math.round(transferred * 10000.0 / total) / 10000.0,
                "promptTokens", row.get("prompt_tokens"),
                "completionTokens", row.get("completion_tokens"),
                "openUnanswered", openUnanswered,
                "conversations", conversations));
    }
}
