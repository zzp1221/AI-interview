package interview.modules.voiceinterview.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

public record CreateSessionRequest(
        String roleType,
        String skillId,
        @Pattern(regexp = "junior|mid|senior") String difficulty,
        String customJdText,
        Long resumeId,
        Boolean introEnabled,
        Boolean techEnabled,
        Boolean projectEnabled,
        Boolean hrEnabled,
        @Min(5) @Max(120) Integer plannedDuration,
        String llmProvider
) {
}

