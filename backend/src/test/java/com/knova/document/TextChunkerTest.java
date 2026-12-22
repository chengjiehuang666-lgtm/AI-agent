package com.knova.document;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** TextChunker 纯逻辑测试：不依赖 DB/Spring。 */
class TextChunkerTest {
    private final TextChunker chunker = new TextChunker(); // 目标600/上限800/重叠100

    @Test
    void emptyTextReturnsNoChunks() {
        assertTrue(chunker.chunk("").isEmpty());
        assertTrue(chunker.chunk("  \n\n ").isEmpty());
        assertTrue(chunker.chunk(null).isEmpty());
    }

    @Test
    void shortTextIsOneChunk() {
        List<String> chunks = chunker.chunk("退货政策：签收后七天内可退。");
        assertEquals(1, chunks.size());
        assertEquals("退货政策：签收后七天内可退。", chunks.get(0));
    }

    @Test
    void paragraphsArePackedUpToTarget() {
        // 3 段各 300 字：前两段攒满 600 收一片，第三段带 100 字重叠成第二片
        String p = "甲".repeat(300);
        List<String> chunks = chunker.chunk(p + "\n\n" + p + "\n\n" + p);
        assertEquals(2, chunks.size());
        assertTrue(chunks.get(0).length() >= 600 && chunks.get(0).length() <= 800);
        // 重叠：第二片开头应包含第一片尾部内容
        assertTrue(chunks.get(1).startsWith(chunks.get(0).substring(chunks.get(0).length() - 100)));
    }

    @Test
    void longParagraphIsHardSplitWithOverlap() {
        String p = "乙".repeat(2000);
        List<String> chunks = chunker.chunk(p);
        assertTrue(chunks.size() >= 3);
        for (String c : chunks) {
            assertTrue(c.length() <= 800, "单片不应超过上限 800，实际 " + c.length());
        }
        // 相邻片重叠 100 字
        String first = chunks.get(0);
        assertTrue(chunks.get(1).startsWith(first.substring(first.length() - 100)));
    }

    @Test
    void noTrailingOverlapOnlyChunk() {
        // 恰好攒满收片后，尾巴重叠不应单独成一片
        String p = "丙".repeat(300);
        List<String> chunks = chunker.chunk(p + "\n\n" + p);
        assertEquals(1, chunks.size());
    }
}
