package interview.modules.resume.listener;

import interview.common.constant.AsyncTaskStreamConstants;
import interview.common.model.AsyncTaskStatus;
import interview.infrastructure.redis.RedisService;
import interview.modules.interview.model.ResumeAnalysisResponse;
import interview.modules.resume.model.ResumeEntity;
import interview.modules.resume.repository.ResumeRepository;
import interview.modules.resume.service.ResumeGradingService;
import interview.modules.resume.service.ResumeParseService;
import interview.modules.resume.service.ResumePersistenceService;
import org.junit.jupiter.api.Test;
import org.redisson.api.stream.StreamMessageId;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AnalyzeStreamConsumerTest {
    private final ResumeRepository repository = mock(ResumeRepository.class);
    private final ResumeGradingService grading = mock(ResumeGradingService.class);
    private final ResumePersistenceService persistence = mock(ResumePersistenceService.class);
    private final AnalyzeStreamConsumer consumer = new AnalyzeStreamConsumer(mock(RedisService.class), grading,
            persistence, repository, mock(ResumeParseService.class), mock(AnalyzeStreamProducer.class));
    private final StreamMessageId messageId = new StreamMessageId(1, 0);

    @Test
    void idOnlyPayloadLoadsCurrentResumeText() {
        ResumeEntity resume = new ResumeEntity();
        resume.setUserId(84L);
        resume.setResumeText("数据库中的简历正文");
        when(repository.findById(42L)).thenReturn(Optional.of(resume));
        when(repository.claimAnalysis(eq(42L), eq(AsyncTaskStatus.PENDING), eq(AsyncTaskStatus.PROCESSING),
                anyString(), any())).thenReturn(1);
        ResumeAnalysisResponse report = mock(ResumeAnalysisResponse.class);
        when(grading.analyzeResume(resume.getResumeText(), 84L)).thenReturn(report);
        var payload = consumer.parsePayload(messageId, Map.of(AsyncTaskStreamConstants.FIELD_RESUME_ID, "42"));

        consumer.markProcessing(payload);
        consumer.processBusiness(payload);

        verify(persistence).completeAnalysis(eq(42L), anyString(), eq(report));
    }

    @Test
    void duplicateMessageDoesNotStartAnotherAnalysis() {
        var payload = consumer.parsePayload(messageId, Map.of(AsyncTaskStreamConstants.FIELD_RESUME_ID, "42"));

        consumer.markProcessing(payload);
        consumer.processBusiness(payload);

        verifyNoInteractions(grading, persistence);
    }

    @Test
    void malformedIdIsSkipped() {
        assertThat(consumer.parsePayload(messageId, Map.of(AsyncTaskStreamConstants.FIELD_RESUME_ID, "bad"))).isNull();
    }
}
