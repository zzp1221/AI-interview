package interview.modules.knowledgebase.service;

import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

final class RagSources {
    private static final String FOOTER_START = "\n\n---\n\n参考片段（本次检索提供）：\n\n";

    private RagSources() {
    }

    static String context(List<Document> documents) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < documents.size(); i++) {
            if (i > 0) {
                result.append("\n\n---\n\n");
            }
            result.append("[S").append(i + 1).append("] 来源：")
                    .append(description(documents.get(i))).append('\n')
                    .append(documents.get(i).getText());
        }
        return result.toString();
    }

    static String footer(List<Document> documents) {
        StringBuilder result = new StringBuilder(FOOTER_START);
        for (int i = 0; i < documents.size(); i++) {
            result.append("- [S").append(i + 1).append("] ")
                    .append(description(documents.get(i))).append('\n');
        }
        return result.toString();
    }

    static String withoutFooter(String answer) {
        int footerStart = answer.lastIndexOf(FOOTER_START);
        return footerStart < 0 ? answer : answer.substring(0, footerStart);
    }

    private static String description(Document document) {
        Map<String, Object> metadata = document.getMetadata();
        String name = escapeMetadata(metadata.get("source_name"));
        String kbId = escapeMetadata(metadata.get("kb_id"));
        StringBuilder result = new StringBuilder(name.isBlank() ? "知识库片段" : name);
        if (!kbId.isBlank()) {
            result.append("（知识库 ").append(kbId).append("）");
        }
        String fileName = escapeMetadata(metadata.get("source_filename"));
        if (!fileName.isBlank()) {
            result.append("，原文件：").append(fileName);
        }
        if (metadata.get("chunk_index") instanceof Number index
                && metadata.get("total_chunks") instanceof Number total
                && index.intValue() >= 0 && index.intValue() < total.intValue()) {
            result.append("，第 ").append(index.intValue() + 1).append('/')
                    .append(total.intValue()).append(" 个片段");
        }
        return result.toString();
    }

    private static String escapeMetadata(Object value) {
        if (value == null) {
            return "";
        }
        String singleLine = value.toString().replaceAll("[\\p{Cntrl}\\p{Z}\\s]+", " ").trim();
        StringBuilder escaped = new StringBuilder(singleLine.length());
        for (char character : singleLine.toCharArray()) {
            if ("\\`*_{}[]()#+-.!|<>~&".indexOf(character) >= 0) {
                escaped.append('\\');
            }
            escaped.append(character);
        }
        return escaped.toString();
    }
}
