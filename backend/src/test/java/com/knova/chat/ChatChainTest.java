package com.knova.chat;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class ChatChainTest {
    @Test void completionsUrlNormalizes() {
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                ChatModelClient.completionsUrl("https://api.deepseek.com"));
        assertEquals("https://relay.example/v1/chat/completions",
                ChatModelClient.completionsUrl("https://relay.example/v1/"));
        assertEquals("https://relay.example/v1/chat/completions",
                ChatModelClient.completionsUrl("https://relay.example/v1/chat/completions"));
    }
    @Test void rerankFiltersLowScoreAndCapsPerDoc() {
        RetrievalService svc = new RetrievalService(null, null);
        var hits = List.of(
                new RetrievalService.Hit(1,1,1,"a.txt",0,"x",null,0.9,0.03),
                new RetrievalService.Hit(2,1,1,"a.txt",1,"x",null,0.8,0.02),
                new RetrievalService.Hit(3,1,1,"a.txt",2,"x",null,0.7,0.01),
                new RetrievalService.Hit(4,2,1,"b.txt",0,"x",null,0.2,0.01));
        var kept = svc.rerank(hits, 5);
        assertEquals(2, kept.size());
    }
}
