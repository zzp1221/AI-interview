package interview.modules.knowledgebase.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateKnowledgeBaseQuestionRequest(
        @NotBlank(message = "问题不能为空")
        @Size(max = 2000, message = "问题不能超过2000字")
        String question,
        @NotBlank(message = "分类不能为空")
        @Size(max = 100, message = "分类不能超过100字")
        String category,
        @NotBlank(message = "难度不能为空")
        @Size(max = 20, message = "难度不能超过20字")
        String difficulty,
        @Size(max = 10000, message = "参考答案不能超过10000字")
        String referenceAnswer) {
}
