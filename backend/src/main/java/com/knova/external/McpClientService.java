package com.knova.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 外部 MCP 客户端：Knova 作为客户端去连别人提供的 MCP Server（Streamable HTTP）。
 * 手写 JSON-RPC（initialize → notifications/initialized → tools/list / tools/call），
 * 不引 SDK，好讲；兼容 JSON 与 SSE 两种响应，透传 Mcp-Session-Id。
 * 服务器配置存 external_mcp_servers，Token 只在服务端用、永不下发前端。
 */
@Service
public class McpClientService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final AtomicInteger seq = new AtomicInteger(1);

    public McpClientService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Server(Long id, String name, String url, String token,
                         boolean enabled, String toolsJson) {}

    public List<Server> list(Long ownerId) {
        return jdbc.query("SELECT id,name,url,token,enabled,tools_json::text FROM external_mcp_servers WHERE owner_id=? ORDER BY id",
                (rs, i) -> new Server(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getBoolean(5), rs.getString(6)), ownerId);
    }

    public List<Server> listEnabledWithTools(Long ownerId) {
        return list(ownerId).stream()
                .filter(s -> s.enabled() && s.toolsJson() != null && !s.toolsJson().isBlank())
                .toList();
    }

    public Server get(Long id, Long ownerId) {
        List<Server> rows = jdbc.query(
                "SELECT id,name,url,token,enabled,tools_json::text FROM external_mcp_servers WHERE id=? AND owner_id=?",
                (rs, i) -> new Server(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getBoolean(5), rs.getString(6)), id, ownerId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 聊天工具调用按 id 取（已由 listEnabledWithTools(ownerId) 限定空间）。 */
    public Server get(Long id) {
        List<Server> rows = jdbc.query(
                "SELECT id,name,url,token,enabled,tools_json::text FROM external_mcp_servers WHERE id=?",
                (rs, i) -> new Server(rs.getLong(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getBoolean(5), rs.getString(6)), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Long create(String name, String url, String token, Long ownerId) {
        return jdbc.queryForObject(
                "INSERT INTO external_mcp_servers(name,url,token,owner_id) VALUES (?,?,?,?) RETURNING id",
                Long.class, name, url, blankToNull(token), ownerId);
    }

    public void update(Long id, String name, String url, String token, Boolean enabled, Long ownerId) {
        Server old = get(id, ownerId);
        if (old == null) throw new IllegalArgumentException("MCP 服务器不存在");
        jdbc.update("UPDATE external_mcp_servers SET name=?,url=?,token=?,enabled=?,updated_at=now() WHERE id=? AND owner_id=?",
                name != null ? name : old.name(),
                url != null ? url : old.url(),
                token != null && !token.isBlank() ? token : old.token(),
                enabled != null ? enabled : old.enabled(), id, ownerId);
    }

    public void delete(Long id, Long ownerId) {
        jdbc.update("DELETE FROM external_mcp_servers WHERE id=? AND owner_id=?", id, ownerId);
    }

    /** 测试连接：initialize + tools/list，成功把工具清单存库（聊天时给模型选）。 */
    public JsonNode testAndSaveTools(Server server) throws Exception {
        Session session = open(server);
        JsonNode result = rpc(server, session, "tools/list", mapper.createObjectNode());
        JsonNode tools = result.path("tools");
        if (!tools.isArray()) throw new IllegalStateException("对方没有返回工具列表：" + truncate(result.toString()));
        jdbc.update("UPDATE external_mcp_servers SET tools_json=?::jsonb, updated_at=now() WHERE id=?",
                mapper.writeValueAsString(tools), server.id());
        return tools;
    }

    /** 调用外部工具，返回文本结果（拼 content 里的 text）。 */
    public String callTool(Server server, String toolName, JsonNode arguments) throws Exception {
        Session session = open(server);
        ObjectNode params = mapper.createObjectNode();
        params.put("name", toolName);
        params.set("arguments", arguments != null && arguments.isObject()
                ? arguments : mapper.createObjectNode());
        JsonNode result = rpc(server, session, "tools/call", params);
        StringBuilder sb = new StringBuilder();
        for (JsonNode c : result.path("content")) {
            if ("text".equals(c.path("type").asText())) sb.append(c.path("text").asText()).append("\n");
            else sb.append(c.toString()).append("\n");
        }
        if (sb.isEmpty() && result.has("structuredContent")) sb.append(result.path("structuredContent").toString());
        if (result.path("isError").asBoolean(false)) {
            throw new IllegalStateException("外部工具报错：" + truncate(sb.toString()));
        }
        return sb.toString().trim();
    }

    private static class Session {
        String sessionId;
    }

    private Session open(Server server) throws Exception {
        Session session = new Session();
        ObjectNode params = mapper.createObjectNode();
        params.put("protocolVersion", "2025-03-26");
        ObjectNode caps = params.putObject("capabilities");
        caps.putObject("roots");
        ObjectNode info = params.putObject("clientInfo");
        info.put("name", "knova");
        info.put("version", "1.0");
        rpc(server, session, "initialize", params);
        // 通知对方初始化完成（无响应也无妨）
        try {
            post(server, session, notification("notifications/initialized"));
        } catch (Exception ignored) { }
        return session;
    }

    private ObjectNode notification(String method) {
        ObjectNode n = mapper.createObjectNode();
        n.put("jsonrpc", "2.0");
        n.put("method", method);
        return n;
    }

    private JsonNode rpc(Server server, Session session, String method, JsonNode params) throws Exception {
        ObjectNode req = mapper.createObjectNode();
        req.put("jsonrpc", "2.0");
        req.put("id", seq.getAndIncrement());
        req.put("method", method);
        req.set("params", params);
        JsonNode resp = post(server, session, req);
        if (resp == null) throw new IllegalStateException("外部 MCP 无响应（" + method + "）");
        if (resp.has("error")) {
            throw new IllegalStateException("外部 MCP 返回错误：" + truncate(resp.path("error").toString()));
        }
        return resp.path("result");
    }

    private JsonNode post(Server server, Session session, JsonNode body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(server.url()))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        if (server.token() != null && !server.token().isBlank()) {
            builder.header("Authorization", "Bearer " + server.token());
        }
        if (session.sessionId != null) builder.header("Mcp-Session-Id", session.sessionId);
        HttpResponse<String> resp = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        resp.headers().firstValue("Mcp-Session-Id").ifPresent(v -> session.sessionId = v);
        if (resp.statusCode() == 202 || resp.body() == null || resp.body().isBlank()) return null;
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("外部 MCP HTTP " + resp.statusCode() + "：" + truncate(resp.body()));
        }
        String text = resp.body().trim();
        if (text.startsWith("{")) return mapper.readTree(text);
        // SSE 格式：取最后一条 data: 的 JSON
        JsonNode last = null;
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.startsWith("data:")) {
                String data = line.substring(5).trim();
                if (!data.isEmpty() && !data.equals("[DONE]")) last = mapper.readTree(data);
            }
        }
        return last;
    }

    /** 已启用服务器的工具 → OpenAI function calling 的 tools 数组，名字带服务器 id 防重名。 */
    public List<Map<String, Object>> openAiTools(List<Server> servers) {
        List<Map<String, Object>> tools = new ArrayList<>();
        for (Server s : servers) {
            try {
                JsonNode arr = mapper.readTree(s.toolsJson());
                for (JsonNode t : arr) {
                    String name = "mcp" + s.id() + "__" + t.path("name").asText();
                    Map<String, Object> fn = new java.util.LinkedHashMap<>();
                    fn.put("name", name);
                    fn.put("description", "【外部MCP·" + s.name() + "】" + t.path("description").asText(""));
                    JsonNode schema = t.path("inputSchema");
                    fn.put("parameters", schema.isObject()
                            ? mapper.convertValue(schema, Map.class)
                            : Map.of("type", "object", "properties", Map.of()));
                    tools.add(Map.of("type", "function", "function", fn));
                }
            } catch (Exception ignored) { }
        }
        return tools;
    }

    private String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String truncate(String s) {
        return s == null ? "" : (s.length() > 300 ? s.substring(0, 300) : s);
    }

    public ArrayNode emptyArray() { return mapper.createArrayNode(); }
}
