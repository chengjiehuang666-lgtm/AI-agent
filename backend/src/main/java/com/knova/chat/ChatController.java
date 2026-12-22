package com.knova.chat;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.knova.agent.AgentTools;
import com.knova.agent.WebSearchClient;
import com.knova.auth.User;
import com.knova.auth.UserMapper;
import com.knova.model.ModelConfig;
import com.knova.model.ModelConfigMapper;
import com.knova.external.McpClientService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 智能问答 SSE 接口 POST /api/chat。
 * 流程：建/续会话 → FAQ 优先匹配 → 问题向量化 → 混合检索（向量+全文 RRF）→ 轻量 rerank
 *      → 拼提示词 → 对话模型流式生成（读 model_configs，支持中转站）→ 引用溯源 → 落库。
 * 同一 SSE 通道发 RAG 阶段事件，前端右侧流程面板按事件点亮节点、显示实际模型名。
 * 没有可用对话模型 Key 时发明确 error 事件，绝不假装回答；检索无命中则收集未解决问题。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {
    private final ConversationMapper conversationMapper;
    private final MessageMapper messageMapper;
    private final UserMapper userMapper;
    private final ModelConfigMapper modelConfigMapper;
    private final RetrievalService retrieval;
    private final ChatModelClient chatModel;
    private final AgentTools tools;
    private final WebSearchClient webSearch;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;
    private final McpClientService mcpClient;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public ChatController(ConversationMapper conversationMapper, MessageMapper messageMapper,
                          UserMapper userMapper, ModelConfigMapper modelConfigMapper,
                          RetrievalService retrieval, ChatModelClient chatModel, AgentTools tools,
                          WebSearchClient webSearch,
                          org.springframework.jdbc.core.JdbcTemplate jdbc,
                          McpClientService mcpClient) {
        this.conversationMapper = conversationMapper;
        this.messageMapper = messageMapper;
        this.userMapper = userMapper;
        this.modelConfigMapper = modelConfigMapper;
        this.retrieval = retrieval;
        this.chatModel = chatModel;
        this.tools = tools;
        this.webSearch = webSearch;
        this.jdbc = jdbc;
        this.mcpClient = mcpClient;
    }

    public record ChatRequest(@NotBlank String question, Long conversationId,
                              List<Long> knowledgeBaseIds, Boolean webSearch) {}

    @PostMapping(produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody ChatRequest req, Authentication auth) {
        SseEmitter emitter = new SseEmitter(180_000L);
        String username = auth.getName();
        executor.execute(() -> run(emitter, req, username));
        return emitter;
    }

    private void run(SseEmitter emitter, ChatRequest req, String username) {
        try {
            User user = userMapper.selectOne(
                    new LambdaQueryWrapper<User>().eq(User::getUsername, username));
            Conversation conv = resolveConversation(req, user);
            saveMessage(conv.getId(), "user", req.question(), null);
            send(emitter, "stage", Map.of("stage", "question", "conversationId", conv.getId()));

            // 工具意图：查订单（骨架规则，命中直接走工具并落库）
            Matcher orderMatcher = Pattern.compile("订单[^0-9A-Za-z]*([0-9A-Za-z]{6,})").matcher(req.question());
            if (orderMatcher.find()) {
                String answer = tools.queryOrder(conv.getId(), orderMatcher.group(1));
                finish(emitter, conv, user, answer, List.of(), true, false, null);
                return;
            }

            // 1) FAQ 优先匹配
            send(emitter, "stage", Map.of("stage", "faq"));
            Optional<RetrievalService.FaqHit> faq = retrieval.matchFaq(req.question(), user.getId());
            if (faq.isPresent() && faq.get().similarity() >= 0.45) {
                send(emitter, "hits", Map.of("source", "faq", "hits", List.of(Map.of(
                        "documentName", "FAQ", "question", faq.get().question(),
                        "score", round(faq.get().similarity())))));
                finish(emitter, conv, user, faq.get().answer(),
                        List.of(Map.of("source", "faq", "question", faq.get().question())),
                        true, false, null);
                return;
            }

            // 2) 问题向量化（平台本地 bge-small-zh）
            send(emitter, "stage", Map.of("stage", "embedding", "model", "bge-small-zh"));
            float[] vector = retrieval.embedQuestion(req.question());

            // 3) 混合检索
            send(emitter, "stage", Map.of("stage", "retrieval"));
            List<RetrievalService.Hit> candidates =
                    retrieval.hybridSearch(req.question(), vector, req.knowledgeBaseIds(), 20, user.getId());
            send(emitter, "hits", Map.of("source", "knowledge",
                    "hits", candidates.stream().map(this::hitView).toList()));

            // 4) 轻量 rerank
            List<RetrievalService.Hit> hits = retrieval.rerank(candidates, 5);
            send(emitter, "stage", Map.of("stage", "rerank", "kept", hits.size(),
                    "hits", hits.stream().map(this::hitView).toList()));

            if (hits.isEmpty()) {
                // 联网搜索开且知识库无命中：自动联网查。
                // 填了 Tavily Key 走 Tavily（稳定），没填走免费免 Key 通道（DuckDuckGo Lite）。
                if (Boolean.TRUE.equals(req.webSearch())) {
                    ModelConfig searchCfg = configOfType("SEARCH", user.getId());
                    boolean hasKey = searchCfg != null && searchCfg.getApiKey() != null
                            && !searchCfg.getApiKey().isBlank();
                    send(emitter, "stage", Map.of("stage", "websearch",
                            "mode", hasKey ? "tavily" : "free"));
                    List<WebSearchClient.WebHit> webHits;
                    try {
                        webHits = hasKey
                                ? webSearch.search(searchCfg.getBaseUrl(),
                                        searchCfg.getApiKey(), req.question(), 5)
                                : webSearch.searchFree(req.question(), 5);
                    } catch (WebSearchClient.WebSearchException e) {
                        send(emitter, "error", Map.of("message", e.getMessage()));
                        logUsage(user, conv, null, false, false);
                        emitter.complete();
                        return;
                    }
                    send(emitter, "hits", Map.of("source", "web", "hits", webHits.stream()
                            .map(w -> Map.of("documentName", w.title(), "title", w.title(),
                                    "url", w.url(), "score", round(w.score()),
                                    "content", w.content().length() > 160
                                            ? w.content().substring(0, 160) : w.content()))
                            .toList()));
                    if (webHits.isEmpty()) {
                        jdbc.update("INSERT INTO unanswered_questions(conversation_id, question) VALUES (?,?)",
                                conv.getId(), req.question());
                        finish(emitter, conv, user,
                                "知识库和联网搜索都没有找到相关资料，我已记录下来。您可以换个问法，或补充相关文档到知识库后再问。",
                                List.of(), false, false, null);
                        return;
                    }
                    ModelConfig cfg = chatConfig(user.getId());
                    if (cfg == null || cfg.getApiKey() == null || cfg.getApiKey().isBlank()
                            || cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
                        send(emitter, "error", Map.of("message",
                                "已联网搜索到 " + webHits.size() + " 条网页结果，但对话模型尚未配置 API Key，"
                                + "请到设置页填写接口地址/Key/模型名后可用。"));
                        logUsage(user, conv, null, false, false);
                        emitter.complete();
                        return;
                    }
                    send(emitter, "stage", Map.of("stage", "prompt", "chunks", webHits.size()));
                    send(emitter, "stage", Map.of("stage", "generation", "model", cfg.getModelName()));
                    StringBuilder wp = new StringBuilder("网页搜索结果：\n");
                    for (int i = 0; i < webHits.size(); i++) {
                        wp.append("[").append(i + 1).append("] ").append(webHits.get(i).title())
                          .append(" ").append(webHits.get(i).url()).append("\n")
                          .append(webHits.get(i).content()).append("\n");
                    }
                    wp.append("\n用户问题：").append(req.question());
                    String answer = generate(emitter, cfg, user.getId(),
                            "你是企业智能客服。知识库没有相关资料，以下是联网搜索结果，"
                                    + "只根据这些网页结果回答，不要编造；回答简洁，并在句末用 [1][2] 标注引用编号，"
                                    + "并说明来源是网页。",
                            wp.toString());
                    List<Map<String, Object>> citations = new ArrayList<>();
                    for (int i = 0; i < webHits.size(); i++) {
                        citations.add(Map.of("index", i + 1, "source", "web",
                                "title", webHits.get(i).title(), "url", webHits.get(i).url(),
                                "score", round(webHits.get(i).score())));
                    }
                    send(emitter, "stage", Map.of("stage", "citation", "citations", citations));
                    finish(emitter, conv, user, answer, citations, true, false, cfg.getModelName(), true);
                    return;
                }
                // 知识库无命中但配了外部 MCP 工具：让模型调工具回答
                ModelConfig toolCfg = chatConfig(user.getId());
                if (toolCfg != null && toolCfg.getApiKey() != null && !toolCfg.getApiKey().isBlank()
                        && !mcpClient.listEnabledWithTools(user.getId()).isEmpty()) {
                    send(emitter, "stage", Map.of("stage", "generation", "model", toolCfg.getModelName()));
                    String toolAnswer = generate(emitter, toolCfg, user.getId(),
                            "你是企业智能客服。知识库没有相关资料；如果外部工具能查到就调用工具，"
                                    + "根据工具结果回答并说明来源；工具也查不到就明确说没有找到，不要编造。",
                            "用户问题：" + req.question());
                    finish(emitter, conv, user, toolAnswer, List.of(), true, false,
                            toolCfg.getModelName(), true);
                    return;
                }
                jdbc.update("INSERT INTO unanswered_questions(conversation_id, question) VALUES (?,?)",
                        conv.getId(), req.question());
                String answer = "抱歉，知识库里没有找到能确认这个问题的资料，我已记录下来等待补充。" +
                        "您可以换个问法，或补充相关文档到知识库后再问。";
                finish(emitter, conv, user, answer, List.of(), false, false, null);
                return;
            }

            // 5) 拼提示词 + 对话模型生成（无 Key 明确报错，不假装）
            ModelConfig cfg = chatConfig(user.getId());
            if (cfg == null || cfg.getApiKey() == null || cfg.getApiKey().isBlank()
                    || cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
                send(emitter, "error", Map.of("message",
                        "对话模型尚未配置 API Key（设置页填写接口地址/Key/模型名后可用），" +
                        "检索阶段已完成，命中 " + hits.size() + " 个分片。"));
                logUsage(user, conv, null, true, false);
                emitter.complete();
                return;
            }
            send(emitter, "stage", Map.of("stage", "prompt", "chunks", hits.size()));
            send(emitter, "stage", Map.of("stage", "generation", "model", cfg.getModelName()));
            String prompt = buildPrompt(req.question(), hits);
            String answer = generate(emitter, cfg, user.getId(),
                    "你是企业智能客服。只根据提供的知识库片段回答，片段里没有的不要编造；" +
                            "回答简洁，并在句末用 [1][2] 标注引用编号。" +
                            "如问题需要知识库之外的实时数据且有外部工具可用，可调用工具补充，并说明来源。",
                    prompt);

            List<Map<String, Object>> citations = new ArrayList<>();
            for (int i = 0; i < hits.size(); i++) {
                RetrievalService.Hit h = hits.get(i);
                citations.add(Map.of("index", i + 1, "source", "knowledge",
                        "documentName", h.documentName(), "chunkIndex", h.chunkIndex(),
                        "score", round(h.score())));
            }
            send(emitter, "stage", Map.of("stage", "citation", "citations", citations));
            finish(emitter, conv, user, answer, citations, true, false, cfg.getModelName(), true);
        } catch (Exception e) {
            sendQuiet(emitter, "error", Map.of("message", "问答处理失败：" + e.getMessage()));
            emitter.complete();
        }
    }


    /**
     * 生成回答：配了外部 MCP 工具时走 function calling 循环（模型选工具 → 调外部 MCP
     * → 结果回喂模型，最多 3 轮），阶段事件 toolcall 驱动流程面板；
     * 没配工具走原流式。工具循环失败明确发阶段提示并降级流式，不假装调过。
     */
    private String generate(SseEmitter emitter, ModelConfig cfg, Long ownerId, String system, String userPrompt)
            throws Exception {
        List<McpClientService.Server> servers = mcpClient.listEnabledWithTools(ownerId);
        List<Map<String, Object>> tools = mcpClient.openAiTools(servers);
        if (tools.isEmpty()) {
            return chatModel.stream(cfg, List.of(
                    new ChatModelClient.ChatMessage("system", system),
                    new ChatModelClient.ChatMessage("user", userPrompt)),
                    token -> sendQuiet(emitter, "token", Map.of("text", token)));
        }
        try {
            List<Map<String, Object>> messages = new ArrayList<>();
            messages.add(Map.of("role", "system", "content", system));
            messages.add(Map.of("role", "user", "content", userPrompt));
            for (int round = 0; round < 3; round++) {
                JsonNode message = chatModel.completeWithTools(cfg, messages, tools);
                JsonNode toolCalls = message.path("tool_calls");
                if (!toolCalls.isArray() || toolCalls.isEmpty()) {
                    String content = message.path("content").asText("");
                    sendQuiet(emitter, "token", Map.of("text", content));
                    return content;
                }
                messages.add(mapper.convertValue(message, Map.class));
                for (JsonNode call : toolCalls) {
                    String fnName = call.path("function").path("name").asText("");
                    String argsText = call.path("function").path("arguments").asText("{}");
                    String result;
                    try {
                        int sep = fnName.indexOf("__");
                        Long serverId = Long.parseLong(fnName.substring(3, sep));
                        String toolName = fnName.substring(sep + 2);
                        McpClientService.Server server = mcpClient.get(serverId);
                        sendQuiet(emitter, "stage", Map.of("stage", "toolcall",
                                "server", server != null ? server.name() : String.valueOf(serverId),
                                "tool", toolName));
                        JsonNode args;
                        try { args = mapper.readTree(argsText); }
                        catch (Exception e) { args = mapper.createObjectNode(); }
                        result = server == null ? "工具所属服务器已删除"
                                : mcpClient.callTool(server, toolName, args);
                    } catch (Exception e) {
                        result = "工具调用失败：" + e.getMessage();
                    }
                    messages.add(Map.of("role", "tool",
                            "tool_call_id", call.path("id").asText(""),
                            "content", result));
                }
            }
            String fallback = "外部工具调用轮次已达上限，未能得出结论，请换个问法。";
            sendQuiet(emitter, "token", Map.of("text", fallback));
            return fallback;
        } catch (Exception e) {
            sendQuiet(emitter, "stage", Map.of("stage", "toolcall",
                    "server", "外部MCP", "tool", "调用失败已降级：" + e.getMessage()));
            return chatModel.stream(cfg, List.of(
                    new ChatModelClient.ChatMessage("system", system),
                    new ChatModelClient.ChatMessage("user", userPrompt)),
                    token -> sendQuiet(emitter, "token", Map.of("text", token)));
        }
    }

    private Conversation resolveConversation(ChatRequest req, User user) {
        if (req.conversationId() != null) {
            Conversation c = conversationMapper.selectById(req.conversationId());
            if (c != null && c.getUserId().equals(user.getId())) return c;
        }
        Conversation c = new Conversation();
        c.setUserId(user.getId());
        c.setTitle(req.question().length() > 30 ? req.question().substring(0, 30) : req.question());
        conversationMapper.insert(c);
        return c;
    }

    private ModelConfig chatConfig(Long ownerId) { return configOfType("CHAT", ownerId); }

    private ModelConfig configOfType(String type, Long ownerId) {
        List<ModelConfig> list = modelConfigMapper.selectList(
                new LambdaQueryWrapper<ModelConfig>()
                        .eq(ModelConfig::getType, type)
                        .eq(ModelConfig::getOwnerId, ownerId)
                        .orderByDesc(ModelConfig::getEnabled)
                        .orderByDesc(ModelConfig::getUpdatedAt));
        return list.isEmpty() ? null : list.get(0);
    }

    private String buildPrompt(String question, List<RetrievalService.Hit> hits) {
        StringBuilder sb = new StringBuilder("知识库片段：\n");
        for (int i = 0; i < hits.size(); i++) {
            sb.append("[").append(i + 1).append("] 《").append(hits.get(i).documentName())
              .append("》 ").append(hits.get(i).content()).append("\n");
        }
        sb.append("\n用户问题：").append(question);
        return sb.toString();
    }

    private void finish(SseEmitter emitter, Conversation conv, User user, String answer,
                        List<Map<String, Object>> citations, boolean hit, boolean transferred,
                        String modelName) throws Exception {
        finish(emitter, conv, user, answer, citations, hit, transferred, modelName, false);
    }

    private void finish(SseEmitter emitter, Conversation conv, User user, String answer,
                        List<Map<String, Object>> citations, boolean hit, boolean transferred,
                        String modelName, boolean alreadyStreamed) throws Exception {
        if (!alreadyStreamed) send(emitter, "token", Map.of("text", answer));
        Long messageId = saveMessage(conv.getId(), "assistant", answer, citations);
        logUsage(user, conv, modelName, hit, transferred);
        send(emitter, "done", Map.of("conversationId", conv.getId(), "messageId", messageId,
                "citations", citations, "hit", hit));
        emitter.complete();
    }

    private Long saveMessage(Long conversationId, String role, String content, Object citations) {
        // citations 是 jsonb 列：显式 ::jsonb 转型，避免 MyBatis 把 JSON 当 varchar 写
        String json = null;
        try {
            if (citations != null) json = new com.fasterxml.jackson.databind.ObjectMapper()
                    .writeValueAsString(citations);
        } catch (Exception ignored) {}
        return jdbc.queryForObject(
                "INSERT INTO messages(conversation_id, role, content, citations) VALUES (?,?,?,?::jsonb) RETURNING id",
                Long.class, conversationId, role, content, json);
    }

    private void logUsage(User user, Conversation conv, String modelName, boolean hit, boolean transferred) {
        jdbc.update("INSERT INTO usage_logs(user_id, conversation_id, model_name, hit, transferred) VALUES (?,?,?,?,?)",
                user.getId(), conv.getId(), modelName, hit, transferred);
    }

    private Map<String, Object> hitView(RetrievalService.Hit h) {
        return Map.of("chunkId", h.chunkId(), "documentName", h.documentName(),
                "chunkIndex", h.chunkIndex(), "score", round(h.score()),
                "content", h.content().length() > 120 ? h.content().substring(0, 120) : h.content());
    }

    private double round(double v) { return Math.round(v * 10000) / 10000.0; }

    private void send(SseEmitter emitter, String event, Object data) throws Exception {
        emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    }

    private void sendQuiet(SseEmitter emitter, String event, Object data) {
        try { send(emitter, event, data); } catch (Exception ignored) {}
    }
}
