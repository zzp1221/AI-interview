package interview.modules.interviewschedule.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ParseRequest(
        @NotBlank(message = "文本不能为空")
        @Size(max = 12000, message = "邀约文本不能超过 12000 个字符")
        String rawText,
        @Size(max = 32, message = "来源不能超过 32 个字符")
        String source
) {
}

