package com.manbo.modules.knowledgebase.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TextSplitter;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 结构感知 + 滑动重叠分块器（P1-2）：
 * 1) 识别 Markdown 标题层级，记录章节路径；
 * 2) 按段落/句末标点切分，相邻块保留 overlapChars 字符重叠；
 * 3) 在片段头部注入 "【来源 > 章节】" 上下文前缀，提升单块检索辨识度。
 */
public class StructuredOverlapTextSplitter extends TextSplitter {

    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,4})\\s+(.+?)\\s*$");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[。！？；.!?\n])");

    private final int maxChunkChars;
    private final int overlapChars;
    private final int minChunkChars;
    private final int maxNumChunks;

    public StructuredOverlapTextSplitter(int maxChunkChars, int overlapChars, int minChunkChars, int maxNumChunks) {
        this.maxChunkChars = Math.max(maxChunkChars, 200);
        this.overlapChars = Math.clamp(overlapChars, 0, this.maxChunkChars / 3);
        this.minChunkChars = Math.max(minChunkChars, 50);
        this.maxNumChunks = Math.max(maxNumChunks, 1);
    }

    @Override
    protected List<String> splitText(String text) {
        return splitWithSectionContext(text, "");
    }

    @Override
    public List<Document> apply(List<Document> documents) {
        List<Document> results = new ArrayList<>();
        for (Document doc : documents) {
            String sourceName = String.valueOf(doc.getMetadata().getOrDefault("source_name", "")).trim();
            List<String> pieces = splitWithSectionContext(doc.getText(), sourceName);
            for (String piece : pieces) {
                Map<String, Object> meta = new LinkedHashMap<>(doc.getMetadata());
                results.add(new Document(piece, meta));
                if (results.size() >= maxNumChunks) {
                    return results;
                }
            }
        }
        return results;
    }

    private List<String> splitWithSectionContext(String text, String sourceName) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<Section> sections = parseSections(text);
        List<String> chunks = new ArrayList<>();

        for (Section section : sections) {
            String headerPrefix = buildHeaderPrefix(sourceName, section.headingPath());
            int bodyBudget = Math.max(maxChunkChars - headerPrefix.length(), 150);
            List<String> bodyChunks = splitBodyWithOverlap(section.body(), bodyBudget);
            for (String body : bodyChunks) {
                String trimmed = body.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                chunks.add(headerPrefix.isEmpty() ? trimmed : headerPrefix + "\n" + trimmed);
                if (chunks.size() >= maxNumChunks) {
                    return chunks;
                }
            }
        }
        return chunks;
    }

    private List<Section> parseSections(String text) {
        List<Section> sections = new ArrayList<>();
        Deque<HeadingNode> stack = new ArrayDeque<>();
        StringBuilder currentBody = new StringBuilder();
        String currentPath = "";

        for (String line : text.replace("\r\n", "\n").split("\n", -1)) {
            Matcher m = HEADING_PATTERN.matcher(line);
            if (m.matches()) {
                if (!currentBody.toString().isBlank()) {
                    sections.add(new Section(currentPath, currentBody.toString().trim()));
                    currentBody.setLength(0);
                }
                int level = m.group(1).length();
                String title = m.group(2).trim();
                while (!stack.isEmpty() && stack.peek().level() >= level) {
                    stack.pop();
                }
                stack.push(new HeadingNode(level, title));
                List<String> pathParts = new ArrayList<>();
                Iterator<HeadingNode> it = stack.descendingIterator();
                while (it.hasNext()) {
                    pathParts.add(it.next().title());
                }
                currentPath = String.join(" > ", pathParts);
            } else {
                currentBody.append(line).append('\n');
            }
        }
        if (!currentBody.toString().isBlank()) {
            sections.add(new Section(currentPath, currentBody.toString().trim()));
        }
        return sections.isEmpty() ? List.of(new Section("", text.trim())) : sections;
    }

    private List<String> splitBodyWithOverlap(String body, int budget) {
        if (body.length() <= budget) {
            return List.of(body);
        }
        List<String> units = new ArrayList<>();
        for (String para : body.split("\n{2,}")) {
            String p = para.trim();
            if (p.isEmpty()) continue;
            if (p.length() <= budget) {
                units.add(p);
            } else {
                // 超长段落按句末标点再细拆
                for (String sentence : SENTENCE_SPLIT.split(p)) {
                    String s = sentence.trim();
                    if (!s.isEmpty()) {
                        if (s.length() <= budget) {
                            units.add(s);
                        } else {
                            // 极端无标点长串按字符硬切
                            for (int i = 0; i < s.length(); i += budget) {
                                units.add(s.substring(i, Math.min(i + budget, s.length())));
                            }
                        }
                    }
                }
            }
        }

        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : units) {
            if (!current.isEmpty() && current.length() + 2 + unit.length() > budget) {
                String finalized = current.toString().trim();
                if (finalized.length() >= minChunkChars || result.isEmpty()) {
                    result.add(finalized);
                } else {
                    // 过短尾块合并进上一块
                    int lastIdx = result.size() - 1;
                    result.set(lastIdx, result.get(lastIdx) + "\n" + finalized);
                }
                // 提取尾部 overlap 作为下一块开头
                String tail = overlapChars > 0 && finalized.length() > overlapChars
                        ? finalized.substring(finalized.length() - overlapChars).trim()
                        : "";
                current.setLength(0);
                if (!tail.isEmpty()) {
                    current.append(tail).append("\n");
                }
            }
            if (!current.isEmpty()) {
                current.append("\n");
            }
            current.append(unit);
        }
        String last = current.toString().trim();
        if (!last.isEmpty()) {
            result.add(last);
        }
        return result;
    }

    private String buildHeaderPrefix(String sourceName, String headingPath) {
        if (!sourceName.isEmpty() && !headingPath.isEmpty()) {
            return "【" + sourceName + " > " + headingPath + "】";
        }
        if (!headingPath.isEmpty()) {
            return "【" + headingPath + "】";
        }
        if (!sourceName.isEmpty()) {
            return "【" + sourceName + "】";
        }
        return "";
    }

    private record HeadingNode(int level, String title) {
    }

    private record Section(String headingPath, String body) {
    }
}
