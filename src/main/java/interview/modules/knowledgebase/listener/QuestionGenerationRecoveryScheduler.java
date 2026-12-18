package interview.modules.knowledgebase.listener;

import interview.modules.knowledgebase.model.QuestionGenerationJobEntity;
import interview.modules.knowledgebase.model.QuestionGenerationStatus;
import interview.modules.knowledgebase.service.QuestionGenerationStateService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
public class QuestionGenerationRecoveryScheduler {
    private static final int RECOVERY_BATCH_SIZE = 20;
    private static final int MAX_RECOVERIES = 3;
    private static final Duration STALE_AFTER = Duration.ofMinutes(15);

    private final QuestionGenerationStateService stateService;
    private final QuestionGenerationStreamProducer producer;

    public QuestionGenerationRecoveryScheduler(QuestionGenerationStateService stateService,
                                               QuestionGenerationStreamProducer producer) {
        this.stateService = stateService;
        this.producer = producer;
    }

    @Scheduled(fixedDelayString = "${app.knowledgebase.question-generation.recovery-interval-ms:60000}",
            initialDelayString = "${app.knowledgebase.question-generation.recovery-interval-ms:60000}")
    public void recoverStaleJobs() {
        recover(QuestionGenerationStatus.PROCESSING);
        recover(QuestionGenerationStatus.PENDING);
    }

    private void recover(QuestionGenerationStatus status) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minus(STALE_AFTER);
        List<QuestionGenerationJobEntity> staleJobs = stateService.findStale(status, cutoff,
                PageRequest.of(0, RECOVERY_BATCH_SIZE));
        for (QuestionGenerationJobEntity job : staleJobs) {
            if (!stateService.recover(job.getId(), status, cutoff)) continue;
            QuestionGenerationJobEntity recovered = stateService.findById(job.getId()).orElse(null);
            if (recovered == null) continue;
            if (recovered.getRecoveryCount() >= MAX_RECOVERIES) {
                stateService.failPending(job.getId(),
                        "任务长时间未完成，已自动停止，请重新提交");
                log.warn("题目生成任务恢复次数达到上限: jobId={}", job.getId());
                continue;
            }
            boolean queued = producer.send(job.getId());
            log.info("重新投递卡住的题目生成任务: jobId={}, fromStatus={}, queued={}, recoveryCount={}",
                    job.getId(), status, queued, recovered.getRecoveryCount());
        }
    }
}
