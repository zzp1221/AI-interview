package interview.modules.resume.listener;


import interview.common.async.AbstractStreamConsumer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.common.model.AsyncTaskStatus;
import interview.infrastructure.redis.RedisService;
import interview.modules.interview.model.ResumeAnalysisResponse;
import interview.modules.resume.model.ResumeEntity;
import interview.modules.resume.repository.ResumeRepository;
import interview.modules.resume.service.ResumeGradingService;
import interview.modules.resume.service.ResumeParseService;
import interview.modules.resume.service.ResumePersistenceService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * 简历分析 Stream 消费者
 * 负责从 Redis Stream 消费消息并执行 AI 分析
 */
@Slf4j
@Component
public class AnalyzeStreamConsumer extends AbstractStreamConsumer<AnalyzeStreamConsumer.AnalyzePayload> {

    private final ResumeGradingService gradingService;
    private final ResumePersistenceService persistenceService;
    private final ResumeRepository resumeRepository;
    private final ResumeParseService parseService;
    private final AnalyzeStreamProducer producer;

    public AnalyzeStreamConsumer(
        RedisService redisService,
        ResumeGradingService gradingService,
        ResumePersistenceService persistenceService,
        ResumeRepository resumeRepository,
        ResumeParseService parseService,
        AnalyzeStreamProducer producer
    ) {
        super(redisService);
        this.gradingService = gradingService;
        this.persistenceService = persistenceService;
        this.resumeRepository = resumeRepository;
        this.parseService = parseService;
        this.producer = producer;
    }

    static class AnalyzePayload {
        private final Long resumeId;
        private final String legacyContent;
        private final String attemptId = UUID.randomUUID().toString();
        private boolean claimed;

        AnalyzePayload(Long resumeId, String legacyContent) {
            this.resumeId = resumeId;
            this.legacyContent = legacyContent;
        }
    }

    @Override
    protected String taskDisplayName() {
        return "简历分析";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.RESUME_ANALYZE_STREAM_KEY;
    }

    @Override
    protected String groupName() {
        return AsyncTaskStreamConstants.RESUME_ANALYZE_GROUP_NAME;
    }

    @Override
    protected String consumerPrefix() {
        return AsyncTaskStreamConstants.RESUME_ANALYZE_CONSUMER_PREFIX;
    }

    @Override
    protected String threadName() {
        return "analyze-consumer";
    }

    @Override
    protected AnalyzePayload parsePayload(StreamMessageId messageId, Map<String, String> data) {
        String resumeIdStr = data.get(AsyncTaskStreamConstants.FIELD_RESUME_ID);
        try {
            return new AnalyzePayload(Long.parseLong(resumeIdStr), data.get(AsyncTaskStreamConstants.FIELD_CONTENT));
        } catch (NumberFormatException e) {
            log.warn("消息格式错误，跳过: messageId={}", messageId);
            return null;
        }
    }

    @Override
    protected String payloadIdentifier(AnalyzePayload payload) {
        return "resumeId=" + payload.resumeId;
    }

    @Override
    protected void markProcessing(AnalyzePayload payload) {
        payload.claimed = resumeRepository.claimAnalysis(payload.resumeId, AsyncTaskStatus.PENDING,
                AsyncTaskStatus.PROCESSING, payload.attemptId, LocalDateTime.now()) == 1;
    }

    @Override
    protected void processBusiness(AnalyzePayload payload) {
        if (!payload.claimed) {
            return;
        }

        Long resumeId = payload.resumeId;
        ResumeEntity resume = resumeRepository.findById(resumeId).orElse(null);
        if (resume == null) {
            return;
        }
        String content = resume.getResumeText();
        if (content == null || content.isBlank()) {
            content = payload.legacyContent;
            if ((content == null || content.isBlank()) && resume.getStorageKey() != null) {
                content = parseService.downloadAndParseContent(resume.getStorageKey(), resume.getOriginalFilename());
            }
            if (content == null || content.isBlank()) {
                throw new BusinessException(ErrorCode.RESUME_PARSE_FAILED, "无法获取简历文本内容");
            }
            resumeRepository.cacheAnalysisText(resumeId, payload.attemptId, content);
        }
        ResumeAnalysisResponse analysis = gradingService.analyzeResume(content, resume.getUserId());
        persistenceService.completeAnalysis(resumeId, payload.attemptId, analysis);
    }

    @Override
    protected void markCompleted(AnalyzePayload payload) {
        // 分析报告与完成状态由同一个数据库事务写入。
    }

    @Override
    protected void markFailed(AnalyzePayload payload, String error) {
        String message = "简历分析失败，请稍后重试";
        LocalDateTime now = LocalDateTime.now();
        if (payload.claimed) {
            resumeRepository.finishAnalysisAttempt(payload.resumeId, AsyncTaskStatus.PROCESSING,
                    payload.attemptId, AsyncTaskStatus.FAILED, message, now);
        } else {
            resumeRepository.failQueuedAnalysis(payload.resumeId, AsyncTaskStatus.PENDING,
                    AsyncTaskStatus.FAILED, message, now);
        }
    }

    @Override
    protected void retryMessage(AnalyzePayload payload, int retryCount) {
        if (!payload.claimed || resumeRepository.finishAnalysisAttempt(payload.resumeId, AsyncTaskStatus.PROCESSING,
                payload.attemptId, AsyncTaskStatus.PENDING, null, LocalDateTime.now()) == 1) {
            producer.sendAnalyzeTask(payload.resumeId, retryCount);
        }
    }

}
