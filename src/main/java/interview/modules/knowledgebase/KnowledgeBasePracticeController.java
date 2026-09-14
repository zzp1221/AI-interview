package interview.modules.knowledgebase;

import interview.common.result.Result;
import interview.common.security.CurrentUserProvider;
import interview.modules.interview.model.InterviewSessionDTO;
import interview.modules.knowledgebase.model.StartKnowledgeBasePracticeRequest;
import interview.modules.knowledgebase.service.KnowledgeBasePracticeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class KnowledgeBasePracticeController {
    private final CurrentUserProvider currentUserProvider;
    private final KnowledgeBasePracticeService practiceService;

    @PostMapping("/api/knowledgebase/{knowledgeBaseId}/questions/practice")
    public Result<InterviewSessionDTO> startPractice(
            @PathVariable Long knowledgeBaseId, @Valid @RequestBody StartKnowledgeBasePracticeRequest request) {
        return Result.success(practiceService.start(knowledgeBaseId, currentUserProvider.getRequiredUserId(), request));
    }
}
