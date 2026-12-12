package interview.modules.interview;

import interview.common.result.Result;
import interview.common.security.CurrentUserProvider;
import interview.modules.interview.model.CreateInterviewRequest;
import interview.modules.interview.model.InterviewDetailDTO;
import interview.modules.interview.model.InterviewReportDTO;
import interview.modules.interview.model.InterviewSessionDTO;
import interview.modules.interview.model.SessionListItemDTO;
import interview.modules.interview.model.SubmitAnswerResponse;
import interview.modules.interview.service.InterviewHistoryService;
import interview.modules.interview.service.InterviewPersistenceService;
import interview.modules.interview.service.InterviewSessionService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Validated
@RestController
@RequiredArgsConstructor
public class InterviewController {

    private final InterviewSessionService interviewSessionService;
    private final InterviewHistoryService interviewHistoryService;
    private final InterviewPersistenceService interviewPersistenceService;
    private final CurrentUserProvider currentUserProvider;

    @GetMapping("/api/interview/sessions")
    public Result<List<SessionListItemDTO>> listSessions() {
        List<SessionListItemDTO> items = interviewPersistenceService.findForUser(currentUserProvider.getRequiredUserId()).stream()
                .map(SessionListItemDTO::from)
                .toList();
        return Result.success(items);
    }

    @PostMapping("/api/interview/sessions")
    public Result<InterviewSessionDTO> createSession(@Valid @RequestBody CreateInterviewRequest request) {
        interviewPersistenceService.requireUserResume(request.resumeId(), currentUserProvider.getRequiredUserId());
        return Result.success(interviewSessionService.createSession(request));
    }

    @GetMapping("/api/interview/sessions/{sessionId}")
    public Result<InterviewSessionDTO> getSession(@PathVariable String sessionId) {
        requireAccess(sessionId);
        return Result.success(interviewSessionService.getSession(sessionId));
    }

    @GetMapping("/api/interview/sessions/{sessionId}/unfinished")
    public Result<InterviewSessionDTO> getSessionAsUnfinished(@PathVariable String sessionId) {
        return getSession(sessionId);
    }

    @GetMapping("/api/interview/sessions/unfinished/{resumeId}")
    public Result<InterviewSessionDTO> findUnfinishedSession(@PathVariable Long resumeId) {
        interviewPersistenceService.requireUserResume(resumeId, currentUserProvider.getRequiredUserId());
        return Result.success(interviewSessionService.findUnfinishedSession(resumeId).orElse(null));
    }

    @GetMapping("/api/interview/sessions/{sessionId}/question")
    public Result<Map<String, Object>> getCurrentQuestion(@PathVariable String sessionId) {
        requireAccess(sessionId);
        return Result.success(interviewSessionService.getCurrentQuestionResponse(sessionId));
    }

    @PostMapping("/api/interview/sessions/{sessionId}/answers")
    public Result<SubmitAnswerResponse> submitAnswer(
            @PathVariable String sessionId,
            @Valid @RequestBody AnswerPayload payload
    ) {
        requireAccess(sessionId);
        return Result.success(interviewSessionService.submitAnswer(payload.toSubmitRequest(sessionId)));
    }

    @PutMapping("/api/interview/sessions/{sessionId}/answers")
    public Result<Void> saveAnswer(
            @PathVariable String sessionId,
            @Valid @RequestBody AnswerPayload payload
    ) {
        requireAccess(sessionId);
        interviewSessionService.saveAnswer(payload.toSubmitRequest(sessionId));
        return Result.success();
    }

    @PostMapping("/api/interview/sessions/{sessionId}/complete")
    public Result<Void> completeInterview(@PathVariable String sessionId) {
        requireAccess(sessionId);
        interviewSessionService.completeInterview(sessionId);
        return Result.success();
    }

    @GetMapping("/api/interview/sessions/{sessionId}/report")
    public Result<InterviewReportDTO> getReport(@PathVariable String sessionId) {
        requireAccess(sessionId);
        return Result.success(interviewSessionService.generateReport(sessionId));
    }

    @GetMapping("/api/interview/sessions/{sessionId}/details")
    public Result<InterviewDetailDTO> getInterviewDetail(@PathVariable String sessionId) {
        requireAccess(sessionId);
        return Result.success(interviewHistoryService.getInterviewDetail(sessionId));
    }

    @GetMapping("/api/interview/sessions/{sessionId}/export")
    public ResponseEntity<byte[]> exportInterviewPdf(@PathVariable String sessionId) {
        requireAccess(sessionId);
        byte[] pdfBytes = interviewHistoryService.exportInterviewPdf(sessionId);
        String filename = "面试报告_" + sessionId + ".pdf";
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename, StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(pdfBytes);
    }

    @DeleteMapping("/api/interview/sessions/{sessionId}")
    public Result<Void> deleteInterview(@PathVariable String sessionId) {
        requireAccess(sessionId);
        interviewSessionService.deleteSession(sessionId);
        return Result.success();
    }

    private void requireAccess(String sessionId) {
        interviewPersistenceService.requireUserSession(sessionId, currentUserProvider.getRequiredUserId());
    }

    public record AnswerPayload(
            @NotNull(message = "问题索引不能为空")
            @Min(value = 0, message = "问题索引无效")
            Integer questionIndex,
            @NotBlank(message = "答案不能为空")
            String answer
    ) {
        interview.modules.interview.model.SubmitAnswerRequest toSubmitRequest(String sessionId) {
            return new interview.modules.interview.model.SubmitAnswerRequest(sessionId, questionIndex, answer);
        }
    }
}
