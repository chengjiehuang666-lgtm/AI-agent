package com.knova.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 渠道回调端点：飞书 / 钉钉 / 企业微信 / 微信公众号把用户消息推到这里，
 * 走知识库问答后按各平台方式回复。凭证在设置页「外部接入」填（channel_configs），
 * 没填凭证时端点仍可达（验证 challenge/echostr），但不真发回复。
 * 真连通前提：公网域名 + HTTPS（各平台后台填回调地址时强制要求）。
 */
@RestController
@RequestMapping("/api/channels")
public class ChannelCallbackController {
    private final ChannelConfigService channels;
    private final ChannelQaService qa;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService executor = Executors.newCachedThreadPool();

    public ChannelCallbackController(ChannelConfigService channels, ChannelQaService qa) {
        this.channels = channels;
        this.qa = qa;
    }

    /* ---------------- 飞书 ----------------
       事件订阅回调：url_verification 回 challenge；im.message.receive_v1 取文本，
       异步问答后用 tenant_access_token 调 im/v1/messages 回复原消息。 */
    @PostMapping(value = "/feishu/callback", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> feishu(@RequestBody String body) {
        try {
            JsonNode root = mapper.readTree(body);
            if ("url_verification".equals(root.path("type").asText())) {
                return Map.of("challenge", root.path("challenge").asText());
            }
            JsonNode event = root.path("event");
            String messageId = event.path("message").path("message_id").asText("");
            String content = event.path("message").path("content").asText("");
            String text = "";
            try { text = mapper.readTree(content).path("text").asText(""); } catch (Exception ignored) { }
            text = text.replaceAll("@_user_\\d+", "").trim();
            if (!text.isBlank() && !messageId.isBlank()) {
                String question = text;
                executor.execute(() -> {
                    try {
                        String answer = qa.ask(question, null).text();
                        feishuReply(messageId, answer);
                    } catch (Exception ignored) { }
                });
            }
        } catch (Exception ignored) { }
        return Map.of();
    }

    private void feishuReply(String messageId, String answer) throws Exception {
        String appId = channels.get("feishu", "appId");
        String appSecret = channels.get("feishu", "appSecret");
        if (blank(appId) || blank(appSecret)) return;
        String tokenResp = postJson("https://open.feishu.cn/open-apis/auth/v3/tenant_access_token/internal",
                null, Map.of("app_id", appId, "app_secret", appSecret));
        String token = mapper.readTree(tokenResp).path("tenant_access_token").asText("");
        if (token.isBlank()) return;
        Map<String, Object> payload = Map.of(
                "msg_type", "text",
                "content", mapper.writeValueAsString(Map.of("text", answer)));
        postJson("https://open.feishu.cn/open-apis/im/v1/messages/" + messageId + "/reply",
                token, payload);
    }

    /* ---------------- 钉钉 ----------------
       企业机器人回调：body 含 text.content 与 sessionWebhook，异步问答后 POST sessionWebhook 回复。
       配了 appSecret 且带签名头时验签（HMAC-SHA256(timestamp\nsecret) Base64）。 */
    @PostMapping(value = "/dingtalk/callback", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> dingtalk(@RequestBody String body,
                                        @RequestHeader(value = "timestamp", required = false) String timestamp,
                                        @RequestHeader(value = "sign", required = false) String sign) {
        try {
            String secret = channels.get("dingtalk", "appSecret");
            if (!blank(secret) && timestamp != null && sign != null
                    && !dingtalkSignOk(secret, timestamp, sign)) {
                return Map.of("errcode", 403, "errmsg", "sign mismatch");
            }
            JsonNode root = mapper.readTree(body);
            String text = root.path("text").path("content").asText("").trim();
            String webhook = root.path("sessionWebhook").asText("");
            if (!text.isBlank() && !webhook.isBlank()) {
                executor.execute(() -> {
                    try {
                        String answer = qa.ask(text, null).text();
                        postJson(webhook, null, Map.of("msgtype", "text",
                                "text", Map.of("content", answer)));
                    } catch (Exception ignored) { }
                });
            }
        } catch (Exception ignored) { }
        return Map.of();
    }

    private boolean dingtalkSignOk(String secret, String timestamp, String sign) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal((timestamp + "\n" + secret).getBytes(StandardCharsets.UTF_8));
            String expected = Base64.getEncoder().encodeToString(raw);
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                    sign.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }

    /* ---------------- 企业微信 ----------------
       自建应用回调：GET 验证 echostr（加密模式需 EncodingAESKey 解密），
       POST 加密 XML 解密取 Content，问答后加密被动回复。没配 AESKey 时按明文 XML 处理（仅联调）。 */
    @GetMapping(value = "/wecom/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public String wecomVerify(@RequestParam(required = false) String echostr) {
        if (echostr == null) return "";
        String aesKey = channels.get("wecom", "encodingAesKey");
        if (blank(aesKey)) return echostr;
        try {
            return wecomDecrypt(aesKey, echostr);
        } catch (Exception e) {
            return "";
        }
    }

    @PostMapping(value = "/wecom/callback", produces = MediaType.APPLICATION_XML_VALUE)
    public String wecom(@RequestBody String body,
                        @RequestParam(required = false) String msg_signature,
                        @RequestParam(required = false) String timestamp,
                        @RequestParam(required = false) String nonce) {
        try {
            String aesKey = channels.get("wecom", "encodingAesKey");
            String xml = body;
            String encrypt = xmlTag(body, "Encrypt");
            if (!blank(aesKey) && encrypt != null) {
                xml = wecomDecrypt(aesKey, encrypt);
            }
            String content = xmlTag(xml, "Content");
            String from = xmlTag(xml, "FromUserName");
            String to = xmlTag(xml, "ToUserName");
            if (content == null || content.isBlank()) return "success";
            String answer = qa.ask(content.trim(), null).text();
            String reply = "<xml><ToUserName><![CDATA[" + nz(from) + "]]></ToUserName>"
                    + "<FromUserName><![CDATA[" + nz(to) + "]]></FromUserName>"
                    + "<CreateTime>" + (System.currentTimeMillis() / 1000) + "</CreateTime>"
                    + "<MsgType><![CDATA[text]]></MsgType>"
                    + "<Content><![CDATA[" + answer + "]]></Content></xml>";
            if (!blank(aesKey) && encrypt != null) {
                String corpId = nz(channels.get("wecom", "corpId"));
                String enc = wecomEncrypt(aesKey, corpId, reply);
                String ts = String.valueOf(System.currentTimeMillis() / 1000);
                String nn = UUID.randomUUID().toString().substring(0, 8);
                String token = nz(channels.get("wecom", "token"));
                String sig = sha1Sorted(token, ts, nn, enc);
                return "<xml><Encrypt><![CDATA[" + enc + "]]></Encrypt>"
                        + "<MsgSignature><![CDATA[" + sig + "]]></MsgSignature>"
                        + "<TimeStamp>" + ts + "</TimeStamp>"
                        + "<Nonce><![CDATA[" + nn + "]]></Nonce></xml>";
            }
            return reply;
        } catch (Exception e) {
            return "success";
        }
    }

    /* ---------------- 微信公众号 ----------------
       个人微信没有官方接口（第三方协议有封号风险，不做）。
       公众号/小程序客服：GET echostr 验证，POST 明文 XML 被动回复（需企业资质凭证）。
       配了 token 时验签 sha1(token,timestamp,nonce)。 */
    @GetMapping(value = "/wechat/callback", produces = MediaType.TEXT_PLAIN_VALUE)
    public String wechatVerify(@RequestParam(required = false) String echostr,
                               @RequestParam(required = false) String signature,
                               @RequestParam(required = false) String timestamp,
                               @RequestParam(required = false) String nonce) {
        String token = channels.get("wechat", "token");
        if (!blank(token) && signature != null
                && !signature.equals(sha1Sorted(token, nz(timestamp), nz(nonce)))) {
            return "";
        }
        return echostr == null ? "" : echostr;
    }

    @PostMapping(value = "/wechat/callback", produces = MediaType.APPLICATION_XML_VALUE)
    public String wechat(@RequestBody String body) {
        try {
            String content = xmlTag(body, "Content");
            String from = xmlTag(body, "FromUserName");
            String to = xmlTag(body, "ToUserName");
            if (content == null || content.isBlank()) return "success";
            String answer = qa.ask(content.trim(), null).text();
            return "<xml><ToUserName><![CDATA[" + nz(from) + "]]></ToUserName>"
                    + "<FromUserName><![CDATA[" + nz(to) + "]]></FromUserName>"
                    + "<CreateTime>" + (System.currentTimeMillis() / 1000) + "</CreateTime>"
                    + "<MsgType><![CDATA[text]]></MsgType>"
                    + "<Content><![CDATA[" + answer + "]]></Content></xml>";
        } catch (Exception e) {
            return "success";
        }
    }

    /* ---------------- 工具 ---------------- */

    private String postJson(String url, String bearer, Map<String, Object> payload) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(payload), StandardCharsets.UTF_8));
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).body();
    }

    private String xmlTag(String xml, String tag) {
        if (xml == null) return null;
        Matcher m = Pattern.compile("<" + tag + ">(?:<!\\[CDATA\\[)?(.*?)(?:]]>)?</" + tag + ">",
                Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1) : null;
    }

    private boolean blank(String s) { return s == null || s.isBlank(); }
    private String nz(String s) { return s == null ? "" : s; }

    private String sha1Sorted(String... parts) {
        try {
            String[] arr = parts.clone();
            Arrays.sort(arr);
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(String.join("", arr).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 企业微信加解密：AES-256-CBC，key=Base64(EncodingAESKey+"=")，iv=key 前 16 字节，
     *  明文 = 16 随机字节 + 4 字节长度 + 消息 + corpId，PKCS7 填充到 32 字节块。 */
    private byte[] aesKeyBytes(String encodingAesKey) {
        return Base64.getDecoder().decode(encodingAesKey + "=");
    }

    private String wecomDecrypt(String encodingAesKey, String cipherText) throws Exception {
        byte[] key = aesKeyBytes(encodingAesKey);
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(Arrays.copyOfRange(key, 0, 16)));
        byte[] plain = cipher.doFinal(Base64.getDecoder().decode(cipherText));
        int pad = plain[plain.length - 1] & 0xFF;
        plain = Arrays.copyOfRange(plain, 0, plain.length - pad);
        int len = ((plain[16] & 0xFF) << 24) | ((plain[17] & 0xFF) << 16)
                | ((plain[18] & 0xFF) << 8) | (plain[19] & 0xFF);
        return new String(plain, 20, len, StandardCharsets.UTF_8);
    }

    private String wecomEncrypt(String encodingAesKey, String corpId, String msg) throws Exception {
        byte[] key = aesKeyBytes(encodingAesKey);
        byte[] msgBytes = msg.getBytes(StandardCharsets.UTF_8);
        byte[] corpBytes = corpId.getBytes(StandardCharsets.UTF_8);
        byte[] random = new byte[16];
        new java.security.SecureRandom().nextBytes(random);
        int total = 16 + 4 + msgBytes.length + corpBytes.length;
        int pad = 32 - (total % 32);
        byte[] plain = new byte[total + pad];
        System.arraycopy(random, 0, plain, 0, 16);
        plain[16] = (byte) (msgBytes.length >> 24);
        plain[17] = (byte) (msgBytes.length >> 16);
        plain[18] = (byte) (msgBytes.length >> 8);
        plain[19] = (byte) msgBytes.length;
        System.arraycopy(msgBytes, 0, plain, 20, msgBytes.length);
        System.arraycopy(corpBytes, 0, plain, 20 + msgBytes.length, corpBytes.length);
        Arrays.fill(plain, total, total + pad, (byte) pad);
        Cipher cipher = Cipher.getInstance("AES/CBC/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new IvParameterSpec(Arrays.copyOfRange(key, 0, 16)));
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain));
    }
}
