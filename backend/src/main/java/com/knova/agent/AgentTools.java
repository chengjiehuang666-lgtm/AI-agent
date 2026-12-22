package com.knova.agent;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Agent 工具（骨架实现）：查订单（模拟数据）+ 转人工建工单。
 * 每次调用写 tool_call_logs，支撑流程面板回放与统计。
 * 联网搜索待搜索 API Key（Tavily/博查），未接通前不假装可用。
 */
@Component
public class AgentTools {
    private final JdbcTemplate jdbc;

    public AgentTools(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 查订单状态：模拟数据（演示用），真实接入时换成订单系统 API。 */
    public String queryOrder(Long conversationId, String orderId) {
        long start = System.currentTimeMillis();
        Map<String, String> mock = Map.of(
                "status", "已发货",
                "carrier", "顺丰速运",
                "eta", "预计明天送达");
        String result = "订单 " + orderId + "：" + mock.get("status") + "，" +
                mock.get("carrier") + "，" + mock.get("eta") + "（模拟数据）";
        log(conversationId, "queryOrder", "{\"orderId\":\"" + orderId + "\"}", result, start);
        return result;
    }

    /** 转人工：写 tickets 工单，返回工单号。 */
    public long createTicket(Long conversationId, Long userId, String title, String description) {
        long start = System.currentTimeMillis();
        Long id = jdbc.queryForObject(
                "INSERT INTO tickets(conversation_id, user_id, title, description) VALUES (?,?,?,?) RETURNING id",
                Long.class, conversationId, userId, title, description);
        log(conversationId, "createTicket", "{\"title\":\"" + title.replace("\"", "'") + "\"}",
                "ticketId=" + id, start);
        return id;
    }

    private void log(Long conversationId, String tool, String argsJson, String result, long start) {
        jdbc.update("INSERT INTO tool_call_logs(conversation_id, tool_name, arguments, result, success, duration_ms) " +
                        "VALUES (?,?,?::jsonb,?,true,?)",
                conversationId, tool, argsJson, result, System.currentTimeMillis() - start);
    }
}
