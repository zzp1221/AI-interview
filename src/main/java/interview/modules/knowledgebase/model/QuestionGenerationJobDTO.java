package interview.modules.knowledgebase.model;

import java.time.LocalDateTime;

public record QuestionGenerationJobDTO(
        Long id,
        Long knowledgeBaseId,
        QuestionGenerationStatus status,
        int requestedCount,
        int generatedCount,
        String errorMessage,
        LocalDateTime updatedAt) {
}
