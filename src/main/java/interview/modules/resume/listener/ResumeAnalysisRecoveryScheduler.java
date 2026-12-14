package interview.modules.resume.listener;

import interview.common.model.AsyncTaskStatus;
import interview.modules.resume.repository.ResumeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class ResumeAnalysisRecoveryScheduler {
    private static final int BATCH_SIZE = 50;
    private static final int MAX_RECOVERIES = 3;

    private final ResumeRepository resumeRepository;
    private final AnalyzeStreamProducer producer;

    @Scheduled(fixedDelayString = "${app.resume.analysis.recovery-interval-ms:60000}",
            initialDelayString = "${app.resume.analysis.recovery-interval-ms:60000}")
    public void recoverStuckTasks() {
        recover(AsyncTaskStatus.PENDING, Duration.ofMinutes(5));
        recover(AsyncTaskStatus.PROCESSING, Duration.ofMinutes(30));
    }

    private void recover(AsyncTaskStatus status, Duration threshold) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime cutoff = now.minus(threshold);
        for (Long id : resumeRepository.findStaleAnalyses(status, cutoff, PageRequest.of(0, BATCH_SIZE))) {
            if (resumeRepository.recoverStaleAnalysis(id, status, AsyncTaskStatus.PENDING, cutoff, now) != 1) {
                continue;
            }
            resumeRepository.findAnalyzeRecoveryCount(id).ifPresent(count -> {
                if (count > MAX_RECOVERIES) {
                    resumeRepository.failQueuedAnalysis(id, AsyncTaskStatus.PENDING, AsyncTaskStatus.FAILED,
                            "分析任务自动恢复次数已达上限，请手动重试", now);
                } else {
                    log.info("重新投递超时的简历分析任务: resumeId={}, recoveryCount={}", id, count);
                    producer.sendAnalyzeTask(id);
                }
            });
        }
    }
}
