package com.knova.document;

import java.util.ArrayList;
import java.util.List;

/**
 * 文本分片器（纯逻辑，可单测）。
 * 策略（方案定版）：按段落优先切，目标 500–800 字/片，相邻片重叠约 100 字，
 * 避免关键句被切断在两片边界导致检索不到。
 * 实现：先按空行切段落，逐段往当前片里攒；攒到目标长度就收片，
 * 下一片开头带上上一片尾部 overlap 字；单段超长时按固定窗口硬切（同样带重叠）。
 */
public class TextChunker {
    private final int targetSize;
    private final int maxSize;
    private final int overlap;

    public TextChunker() {
        this(600, 800, 100);
    }

    public TextChunker(int targetSize, int maxSize, int overlap) {
        this.targetSize = targetSize;
        this.maxSize = maxSize;
        this.overlap = overlap;
    }

    public List<String> chunk(String text) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return chunks;
        }
        StringBuilder current = new StringBuilder();
        for (String paragraph : text.split("\\n\\s*\\n")) {
            String p = paragraph.strip();
            if (p.isEmpty()) continue;

            if (p.length() > maxSize) {
                // 超长段落：先把手头攒的收掉，再对该段硬切
                flush(chunks, current);
                hardSplit(chunks, p);
                continue;
            }
            if (current.length() > 0 && current.length() + p.length() + 1 > maxSize) {
                flush(chunks, current);
            }
            if (current.length() > 0) current.append('\n');
            current.append(p);
            if (current.length() >= targetSize) {
                flush(chunks, current);
            }
        }
        // 收尾：若剩下的只是上一片的重叠尾巴（没有新内容），不要单独成片
        if (current.length() > 0
                && !(current.length() <= overlap && !chunks.isEmpty()
                        && chunks.get(chunks.size() - 1).endsWith(current.toString()))) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    /** 收掉当前片，并把尾部 overlap 字留作下一片的开头。 */
    private void flush(List<String> chunks, StringBuilder current) {
        if (current.length() == 0) return;
        String done = current.toString();
        chunks.add(done);
        current.setLength(0);
        if (overlap > 0 && done.length() > overlap) {
            current.append(done.substring(done.length() - overlap));
        }
    }

    private void hardSplit(List<String> chunks, String p) {
        int step = Math.max(1, maxSize - overlap);
        for (int start = 0; start < p.length(); start += step) {
            int end = Math.min(p.length(), start + maxSize);
            chunks.add(p.substring(start, end));
            if (end == p.length()) break;
        }
    }
}
