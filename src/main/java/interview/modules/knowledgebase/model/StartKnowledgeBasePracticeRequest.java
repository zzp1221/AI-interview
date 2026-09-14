package interview.modules.knowledgebase.model;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record StartKnowledgeBasePracticeRequest(
        @NotNull(message = "请选择简历")
        @Positive(message = "简历无效")
        Long resumeId,
        @NotEmpty(message = "请选择至少一道已发布题目")
        @Size(max = 20, message = "一次最多练习20道题")
        List<@NotNull @Positive Long> questionIds,
        @NotNull(message = "练习请求标识不能为空")
        UUID requestId) {
}
