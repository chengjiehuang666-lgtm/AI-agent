package com.knova.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 联网搜索工具，两条通道：
 * 1) 免费免 Key 通道（默认）：自建 SearXNG 元搜索（聚合 Bing/Google 等引擎），
 *    SearXNG 不可用时再试 DuckDuckGo Lite 公开页。上游引擎可能限流，失败明确报错。
 * 2) 可选增强：管理员在设置页填 Tavily 风格 Key 后走 Tavily 接口，更稳定。
 * Key 只从服务端 model_configs 读，永不回显前端。
 */
@Component
public class WebSearchClient {
    public static final String DEFAULT_BASE_URL = "https://api.tavily.com";

    public record WebHit(String title, String url, String content, double score) {}

    public static class WebSearchException extends RuntimeException {
        public WebSearchException(String message) { super(message); }
    }

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();

    public List<WebHit> search(String baseUrl, String apiKey, String query, int maxResults) {
        String base = (baseUrl == null || baseUrl.isBlank()) ? DEFAULT_BASE_URL : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String url = base.endsWith("/search") ? base : base + "/search";
        try {
            String body = json.writeValueAsString(Map.of(
                    "api_key", apiKey,
                    "query", query,
                    "max_results", maxResults,
                    "include_answer", false));
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() < 200 || res.statusCode() >= 300) {
                throw new WebSearchException("联网搜索接口返回 " + res.statusCode()
                        + "，请检查搜索接口地址和 Key 是否正确");
            }
            JsonNode root = json.readTree(res.body());
            JsonNode results = root.path("results");
            List<WebHit> hits = new ArrayList<>();
            if (results.isArray()) {
                for (JsonNode r : results) {
                    String title = r.path("title").asText("");
                    String link = r.path("url").asText("");
                    String content = r.path("content").asText("");
                    double score = r.path("score").asDouble(0);
                    if (!link.isBlank()) hits.add(new WebHit(title, link, content, score));
                }
            }
            return hits;
        } catch (WebSearchException e) {
            throw e;
        } catch (Exception e) {
            throw new WebSearchException("联网搜索请求失败：" + e.getMessage());
        }
    }

    private static final Pattern LITE_LINK = Pattern.compile(
            "<a[^>]+href='([^']+)'[^>]*class='result-link'[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern LITE_SNIPPET = Pattern.compile(
            "class='result-snippet'[^>]*>(.*?)</td>", Pattern.DOTALL);

    /** 免费免 Key 通道：先自建 SearXNG，失败再试 DuckDuckGo Lite。 */
    public List<WebHit> searchFree(String query, int maxResults) {
        try {
            return searchSearxng(query, maxResults);
        } catch (WebSearchException searxError) {
            try {
                return searchDuckDuckGo(query, maxResults);
            } catch (WebSearchException ddgError) {
                throw new WebSearchException("免费联网搜索暂时不可用：" + searxError.getMessage()
                        + " 可稍后重试，或在设置页填 Tavily Key 走稳定通道。");
            }
        }
    }

    private List<WebHit> searchSearxng(String query, int maxResults) {
        String base = System.getenv().getOrDefault("SEARXNG_BASE_URL", "http://searxng:8080");
        try {
            String url = base + "/search?format=json&q="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/json")
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                throw new WebSearchException("SearXNG 返回 " + res.statusCode());
            }
            JsonNode results = json.readTree(res.body()).path("results");
            List<WebHit> hits = new ArrayList<>();
            if (results.isArray()) {
                for (JsonNode r : results) {
                    if (hits.size() >= maxResults) break;
                    String title = r.path("title").asText("");
                    String link = r.path("url").asText("");
                    String content = r.path("content").asText("");
                    if (!link.isBlank() && !title.isBlank()) {
                        hits.add(new WebHit(title, link, content, r.path("score").asDouble(0)));
                    }
                }
            }
            if (hits.isEmpty()) throw new WebSearchException("SearXNG 没有返回结果");
            return hits;
        } catch (WebSearchException e) {
            throw e;
        } catch (Exception e) {
            throw new WebSearchException("SearXNG 请求失败：" + e.getMessage());
        }
    }

    private List<WebHit> searchDuckDuckGo(String query, int maxResults) {
        try {
            String url = "https://lite.duckduckgo.com/lite/?q="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36")
                    .header("Accept-Language", "zh-CN,zh;q=0.9")
                    .GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            String html = res.body() == null ? "" : res.body();
            if (res.statusCode() != 200 || html.toLowerCase().contains("anomaly")) {
                throw new WebSearchException("免费联网搜索通道暂时不可用（公开搜索端点限流或拦截，HTTP "
                        + res.statusCode() + "）。可稍后重试，或在设置页填 Tavily Key 走稳定通道。");
            }
            List<String> snippets = new ArrayList<>();
            Matcher sm = LITE_SNIPPET.matcher(html);
            while (sm.find()) snippets.add(cleanHtml(sm.group(1)));
            List<WebHit> hits = new ArrayList<>();
            Matcher lm = LITE_LINK.matcher(html);
            while (lm.find() && hits.size() < maxResults) {
                String link = decodeDdgLink(lm.group(1));
                String title = cleanHtml(lm.group(2));
                if (link.isBlank() || title.isBlank()) continue;
                String content = hits.size() < snippets.size() ? snippets.get(hits.size()) : "";
                hits.add(new WebHit(title, link, content, 0));
            }
            if (hits.isEmpty()) {
                throw new WebSearchException("免费联网搜索通道没有返回结果（公开端点可能改版或限流）。"
                        + "可稍后重试，或在设置页填 Tavily Key 走稳定通道。");
            }
            return hits;
        } catch (WebSearchException e) {
            throw e;
        } catch (Exception e) {
            throw new WebSearchException("免费联网搜索请求失败：" + e.getMessage()
                    + "。可稍后重试，或在设置页填 Tavily Key 走稳定通道。");
        }
    }

    private String decodeDdgLink(String href) {
        String h = href.replace("&amp;", "&");
        int i = h.indexOf("uddg=");
        if (i >= 0) {
            String enc = h.substring(i + 5);
            int amp = enc.indexOf('&');
            if (amp >= 0) enc = enc.substring(0, amp);
            try { return URLDecoder.decode(enc, StandardCharsets.UTF_8); } catch (Exception ignored) {}
        }
        if (h.startsWith("//")) return "https:" + h;
        return h;
    }

    private String cleanHtml(String s) {
        return s.replaceAll("<[^>]+>", " ")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#x27;", "'").replace("&nbsp;", " ")
                .replaceAll("\\s+", " ").trim();
    }
}
