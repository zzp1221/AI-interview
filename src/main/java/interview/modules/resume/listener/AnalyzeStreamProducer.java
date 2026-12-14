package interview.modules.resume.listener;


import interview.common.async.AbstractStreamProducer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.common.model.AsyncTaskStatus;
import interview.infrastructure.redis.RedisService;
import interview.modules.resume.repository.ResumeRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 简历分析任务生产者
 * 负责发送分析任务到 Redis Stream
 */
@Slf4j
@Component
public class AnalyzeStreamProducer extends AbstractStreamProducer<AnalyzeStreamProducer.AnalyzeTaskPayload> {

    private final ResumeRepository resumeRepository;

    record AnalyzeTaskPayload(Long resumeId, int retryCount) {}

    public AnalyzeStreamProducer(RedisService redisService, ResumeRepository resumeRepository) {
        super(redisService);
        this.resumeRepository = resumeRepository;
    }

    public boolean sendAnalyzeTask(Long resumeId) {
        return sendAnalyzeTask(resumeId, 0);
    }

    boolean sendAnalyzeTask(Long resumeId, int retryCount) {
        return trySendTask(new AnalyzeTaskPayload(resumeId, retryCount));
    }

    @Override
    protected String taskDisplayName() {
        return "分析";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.RESUME_ANALYZE_STREAM_KEY;
    }

    @Override
    protected Map<String, String> buildMessage(AnalyzeTaskPayload payload) {
        return Map.of(
            AsyncTaskStreamConstants.FIELD_RESUME_ID, payload.resumeId().toString(),
            AsyncTaskStreamConstants.FIELD_RETRY_COUNT, String.valueOf(payload.retryCount())
        );
    }

    @Override
    protected String payloadIdentifier(AnalyzeTaskPayload payload) {
        return "resumeId=" + payload.resumeId();
    }

    @Override
    protected void onSendFailed(AnalyzeTaskPayload payload, String error) {
        resumeRepository.failQueuedAnalysis(payload.resumeId(), AsyncTaskStatus.PENDING,
                AsyncTaskStatus.FAILED, "分析任务投递失败，请稍后重试", LocalDateTime.now());
    }
}
