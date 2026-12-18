package interview.modules.knowledgebase;

import interview.common.result.Result;
import interview.common.security.CurrentUserProvider;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionDTO;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionStatus;
import interview.modules.knowledgebase.model.QuestionGenerationJobDTO;
import interview.modules.knowledgebase.model.QuestionGenerationRequest;
import interview.modules.knowledgebase.model.UpdateKnowledgeBaseQuestionRequest;
import interview.modules.knowledgebase.model.UpdateKnowledgeBaseQuestionStatusRequest;
import interview.modules.knowledgebase.service.KnowledgeBaseQuestionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class KnowledgeBaseQuestionController {
    private final KnowledgeBaseQuestionService questionService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/api/knowledgebase/{knowledgeBaseId}/questions")
    public Result<List<KnowledgeBaseQuestionDTO>> listQuestions(
            @PathVariable Long knowledgeBaseId,
            @RequestParam(required = false) KnowledgeBaseQuestionStatus status,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String keyword) {
        return Result.success(questionService.listQuestions(
                knowledgeBaseId, currentUserProvider.getRequiredUserId(), status, category, keyword));
    }

    @GetMapping("/api/knowledgebase/{knowledgeBaseId}/questions/categories")
    public Result<List<String>> listCategories(@PathVariable Long knowledgeBaseId) {
        return Result.success(questionService.listCategories(knowledgeBaseId, currentUserProvider.getRequiredUserId()));
    }

    @PostMapping("/api/knowledgebase/{knowledgeBaseId}/questions/generate")
    public Result<QuestionGenerationJobDTO> generate(
            @PathVariable Long knowledgeBaseId,
            @Valid @RequestBody QuestionGenerationRequest request) {
        return Result.success(questionService.submitGeneration(
                knowledgeBaseId, currentUserProvider.getRequiredUserId(), request));
    }

    @GetMapping("/api/knowledgebase/question-generation/{jobId}")
    public Result<QuestionGenerationJobDTO> getGenerationJob(@PathVariable Long jobId) {
        return Result.success(questionService.getGenerationJob(jobId, currentUserProvider.getRequiredUserId()));
    }

    @GetMapping("/api/knowledgebase/{knowledgeBaseId}/questions/generation-status")
    public Result<QuestionGenerationJobDTO> getLatestGenerationJob(@PathVariable Long knowledgeBaseId) {
        return Result.success(questionService.getLatestGenerationJob(knowledgeBaseId, currentUserProvider.getRequiredUserId()));
    }

    @PutMapping("/api/knowledgebase/questions/{questionId}")
    public Result<KnowledgeBaseQuestionDTO> updateQuestion(
            @PathVariable Long questionId,
            @Valid @RequestBody UpdateKnowledgeBaseQuestionRequest request) {
        return Result.success(questionService.updateQuestion(
                questionId, currentUserProvider.getRequiredUserId(), request));
    }

    @PutMapping("/api/knowledgebase/questions/{questionId}/status")
    public Result<KnowledgeBaseQuestionDTO> updateStatus(
            @PathVariable Long questionId,
            @Valid @RequestBody UpdateKnowledgeBaseQuestionStatusRequest request) {
        return Result.success(questionService.updateStatus(
                questionId, currentUserProvider.getRequiredUserId(), request.status()));
    }

    @DeleteMapping("/api/knowledgebase/questions/{questionId}")
    public Result<Void> deleteQuestion(@PathVariable Long questionId) {
        questionService.deleteQuestion(questionId, currentUserProvider.getRequiredUserId());
        return Result.success();
    }
}
