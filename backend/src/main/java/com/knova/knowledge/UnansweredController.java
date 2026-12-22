package com.knova.knowledge;

import com.knova.auth.CurrentUser;
import com.knova.common.ApiResponse;
import com.knova.common.BizException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** 未解决问题：问答无命中时自动收集（ChatController 写入），管理员查看并标记已解决。 */
@RestController
@RequestMapping("/api/unanswered")
@PreAuthorize("hasRole('ADMIN')")
public class UnansweredController {
    private final JdbcTemplate jdbc;
    private final CurrentUser currentUser;
    public UnansweredController(JdbcTemplate jdbc, CurrentUser currentUser) {
        this.jdbc = jdbc;
        this.currentUser = currentUser;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(defaultValue = "OPEN") String status, Authentication auth) {
        return ApiResponse.ok(jdbc.queryForList(
                "SELECT u.id, u.conversation_id, u.question, u.status, u.resolution, u.created_at " +
                "FROM unanswered_questions u JOIN conversations c ON c.id = u.conversation_id " +
                "WHERE u.status = ? AND c.user_id = ? ORDER BY u.created_at DESC LIMIT 100",
                status, currentUser.id(auth)));
    }

    public record ResolveRequest(String resolution) {}

    @PutMapping("/{id}/resolve")
    public ApiResponse<Void> resolve(@PathVariable Long id, @RequestBody(required = false) ResolveRequest req,
                                     Authentication auth) {
        int n = jdbc.update(
                "UPDATE unanswered_questions u SET status='RESOLVED', resolution=?, resolved_at=now() " +
                "FROM conversations c WHERE c.id = u.conversation_id AND u.id=? AND c.user_id=?",
                req == null ? null : req.resolution(), id, currentUser.id(auth));
        if (n == 0) throw new BizException(404, "未解决问题不存在");
        return ApiResponse.ok();
    }
}
