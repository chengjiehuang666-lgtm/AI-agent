package com.knova.knowledge;

import com.knova.common.ApiResponse;
import com.knova.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 未解决问题：问答无命中时自动收集（ChatController 写入），管理员查看并标记已解决。 */
@RestController
@RequestMapping("/api/unanswered")
@PreAuthorize("hasRole('ADMIN')")
public class UnansweredController {
    private final JdbcTemplate jdbc;
    public UnansweredController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(defaultValue = "OPEN") String status) {
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT id, conversation_id, question, status, resolution, created_at " +
                "FROM unanswered_questions WHERE status = ? ORDER BY created_at DESC LIMIT 100", status));
    }

    public record ResolveRequest(String resolution) {}

    @PutMapping("/{id}/resolve")
    public ApiResponse<Void> resolve(@PathVariable Long id, @RequestBody(required = false) ResolveRequest req) {
        int n = jdbc.update(
                "UPDATE unanswered_questions SET status='RESOLVED', resolution=?, resolved_at=now() WHERE id=?",
                req == null ? null : req.resolution(), id);
        if (n == 0) throw new BizException(404, "未解决问题不存在");
        return ApiResponse.ok();
    }
}
