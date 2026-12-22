package com.knova.chat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knova.model.ModelConfig;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 对话模型客户端：OpenAI 兼容协议流式调用。
 * 官方 API（DeepSeek/通义/OpenAI 等）、中转站、本地模型（Ollama/LM Studio/vLLM
 * 的 OpenAI 兼容端点）同一套：只认 Base URL + API Key + 模型名，不绑厂商。
 * 配置读 model_configs（Base URL / API Key / 模型名，Key 只在服务端用，永不下发）。
 * 用 JDK HttpClient 读 SSE 增量，逐段回调上层转发给前端，不引额外抽象层，好讲。
 */
@Component
public class ChatModelClient {
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    public record ChatMessage(String role, String content) {}

    /** 流式生成：每收到一段增量文本回调 onToken；返回完整文本。失败抛异常由上层转 error 事件。 */
    public String stream(ModelConfig cfg, List<ChatMessage> messages, Consumer<String> onToken) throws Exception {
        String url = completionsUrl(cfg.getBaseUrl());
        Map<String, Object> body = Map.of(
                "model", cfg.getModelName(),
                "messages", messages.stream()
                        .map(m -> Map.of("role", m.role(), "content", m.content())).toList(),
                "stream", true,
                "temperature", cfg.getTemperature() == null ? 0.3 : cfg.getTemperature());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        // 本地模型（Ollama 等）通常不需要 Key：有 Key 才带 Authorization
        if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + cfg.getApiKey());
        }
        HttpRequest req = builder.build();
        HttpResponse<java.io.InputStream> resp = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            String err = new String(resp.body().readAllBytes(), StandardCharsets.UTF_8);
            throw new IllegalStateException("对话模型返回 HTTP " + resp.statusCode() + "：" + truncate(err));
        }
        StringBuilder full = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.equals("[DONE]")) break;
                JsonNode node = mapper.readTree(data);
                JsonNode delta = node.path("choices").path(0).path("delta").path("content");
                if (delta.isTextual() && !delta.asText().isEmpty()) {
                    full.append(delta.asText());
                    onToken.accept(delta.asText());
                }
            }
        }
        return full.toString();
    }

    /**
     * 非流式补全（带工具）：外部 MCP 工具调用循环用。
     * messages/tools 都是 OpenAI 格式的 Map 结构，返回 choices[0].message 节点
     * （含 content 或 tool_calls）。模型不支持 function calling 时抛明确异常，上层降级。
     */
    public JsonNode completeWithTools(ModelConfig cfg, List<Map<String, Object>> messages,
                                      List<Map<String, Object>> tools) throws Exception {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("model", cfg.getModelName());
        body.put("messages", messages);
        body.put("tools", tools);
        body.put("stream", false);
        body.put("temperature", cfg.getTemperature() == null ? 0.3 : cfg.getTemperature());
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(completionsUrl(cfg.getBaseUrl())))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(body), StandardCharsets.UTF_8));
        if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + cfg.getApiKey());
        }
        HttpResponse<String> resp = http.send(builder.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            throw new IllegalStateException("对话模型返回 HTTP " + resp.statusCode()
                    + "：" + truncate(extractError(resp.body())));
        }
        return mapper.readTree(resp.body()).path("choices").path(0).path("message");
    }

    public record TestResult(boolean ok, String message, long latencyMs) {}

    /**
     * 真连接测试：向 {baseUrl}/chat/completions 发一条最小请求（ping，只回 1 token）。
     * 成功/失败都返回可读原因（HTTP 状态 + 服务端错误信息 / 连接异常），不假装测通。
     */
    public TestResult test(String baseUrl, String apiKey, String modelName) {
        long start = System.currentTimeMillis();
        try {
            URI uri = URI.create(completionsUrl(baseUrl));
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                return new TestResult(false, "接口地址必须是 http:// 或 https:// 开头", 0);
            }
            if ("169.254.169.254".equals(uri.getHost())) {
                return new TestResult(false, "该地址不允许作为模型接口", 0);
            }
            Map<String, Object> body = Map.of(
                    "model", modelName,
                    "messages", List.of(Map.of("role", "user", "content", "ping")),
                    "stream", false,
                    "max_tokens", 1);
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8));
            if (apiKey != null && !apiKey.isBlank()) {
                builder.header("Authorization", "Bearer " + apiKey);
            }
            HttpResponse<String> resp = http.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            long ms = System.currentTimeMillis() - start;
            if (resp.statusCode() == 200) {
                return new TestResult(true, "连接成功，模型「" + modelName + "」可用（" + ms + "ms）", ms);
            }
            return new TestResult(false,
                    "连接失败：HTTP " + resp.statusCode() + " " + extractError(resp.body()), ms);
        } catch (Exception e) {
            long ms = System.currentTimeMillis() - start;
            String hint = "";
            String msg = String.valueOf(e.getMessage());
            if (msg.contains("Connection refused") || e instanceof java.net.ConnectException) {
                hint = "（连不上该地址：本地模型请确认服务已启动且地址能从服务器访问，localhost 指的是服务器自己）";
            } else if (e instanceof java.net.http.HttpTimeoutException) {
                hint = "（超时：地址无响应，检查地址/端口/网络）";
            }
            return new TestResult(false, "连接失败：" + e.getClass().getSimpleName() + " " + msg + hint, ms);
        }
    }

    private String extractError(String body) {
        if (body == null || body.isBlank()) return "";
        try {
            JsonNode err = mapper.readTree(body).path("error");
            String m = err.path("message").asText("");
            if (!m.isBlank()) return truncate(m);
        } catch (Exception ignored) { }
        return truncate(body);
    }

    /** Base URL 归一化：带不带 /v1 都能用（中转站两种填法都有）。 */
    static String completionsUrl(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/chat/completions")) return base;
        if (base.endsWith("/v1")) return base + "/chat/completions";
        return base + "/v1/chat/completions";
    }

    private String truncate(String s) {
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
