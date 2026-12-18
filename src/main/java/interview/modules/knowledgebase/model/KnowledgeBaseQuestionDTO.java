package interview.modules.knowledgebase.model;

import java.time.LocalDateTime;
import java.util.List;

public record KnowledgeBaseQuestionDTO(
        Long id,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String category,
        String difficulty,
        String question,
        String referenceAnswer,
        List<String> keyPoints,
        String sourceContext,
        KnowledgeBaseQuestionStatus status,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {
}
