package com.knova.document;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Embedding 客户端：调 OpenAI 兼容接口 POST {base-url}/embeddings。
 * 默认指向本地 bge-small-zh 服务（http://localhost:8001/v1，512 维，平台提供、客户无需配置）。
 * 请求体 {model, input:[...]}，响应 data[].embedding 为向量数组。
 */
@Component
public class EmbeddingClient {
    private final RestClient restClient;
    private final String model;

    public EmbeddingClient(@Value("${knova.embedding.base-url:http://localhost:8001/v1}") String baseUrl,
                           @Value("${knova.embedding.model:bge-small-zh}") String model,
                           @Value("${knova.embedding.api-key:}") String apiKey) {
        this.model = model;
        RestClient.Builder builder = RestClient.builder().baseUrl(baseUrl);
        if (apiKey != null && !apiKey.isBlank()) {
            builder.defaultHeader("Authorization", "Bearer " + apiKey);
        }
        this.restClient = builder.build();
    }

    /** 批量向量化，返回与输入等长、等序的向量列表。 */
    public List<float[]> embed(List<String> texts) {
        JsonNode resp = restClient.post()
                .uri("/embeddings")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "input", texts))
                .retrieve()
                .body(JsonNode.class);
        if (resp == null || !resp.has("data")) {
            throw new IllegalStateException("Embedding 服务返回异常: " + resp);
        }
        List<float[]> vectors = new ArrayList<>();
        for (JsonNode item : resp.get("data")) {
            JsonNode arr = item.get("embedding");
            float[] v = new float[arr.size()];
            for (int i = 0; i < arr.size(); i++) {
                v[i] = (float) arr.get(i).asDouble();
            }
            vectors.add(v);
        }
        if (vectors.size() != texts.size()) {
            throw new IllegalStateException("Embedding 返回数量与输入不一致");
        }
        return vectors;
    }
}
