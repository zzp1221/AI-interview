package interview.modules.knowledgebase.model;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;

public record QuestionGenerationRequest(
        @Min(value = 1, message = "至少生成1题")
        @Max(value = 20, message = "每次最多生成20题")
        int questionCount,
        @Pattern(regexp = "junior|mid|senior", message = "题目难度不合法")
        String difficulty) {
}
