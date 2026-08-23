package interview.modules.knowledgebase.listener;

import interview.common.async.AbstractStreamConsumer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.infrastructure.redis.RedisService;
import interview.modules.knowledgebase.service.KnowledgeBaseQuestionGenerationService;
import interview.modules.knowledgebase.service.QuestionGenerationStateService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.util.Map;

@Slf4j
@Component
public class QuestionGenerationStreamConsumer extends AbstractStreamConsumer<QuestionGenerationStreamConsumer.Payload> {
    private final KnowledgeBaseQuestionGenerationService generationService;
    private final QuestionGenerationStateService stateService;

    QuestionGenerationStreamConsumer(RedisService redisService,
                                     KnowledgeBaseQuestionGenerationService generationService,
                                     QuestionGenerationStateService stateService) {
        super(redisService);
        this.generationService = generationService;
        this.stateService = stateService;
    }

    @Override
    protected String taskDisplayName() {
        return "知识库题目生成";
    }

    @Override
    protected String streamKey() {
        return QuestionGenerationStreamProducer.STREAM_KEY;
    }

    @Override
    protected String groupName() {
        return "question-generation-group";
    }

    @Override
    protected String consumerPrefix() {
        return "question-generation-consumer-";
    }

    @Override
    protected String threadName() {
        return "question-generation-consumer";
    }

    @Override
    protected Payload parsePayload(StreamMessageId messageId, Map<String, String> data) {
        try {
            return new Payload(Long.parseLong(data.get("jobId")));
        } catch (NumberFormatException error) {
            log.warn("题目生成任务 ID 无效，跳过消息: messageId={}", messageId);
            return null;
        }
    }

    @Override
    protected String payloadIdentifier(Payload payload) {
        return "jobId=" + payload.jobId();
    }

    @Override
    protected void markProcessing(Payload payload) {
        payload.attemptId = stateService.claim(payload.jobId());
    }

    @Override
    protected void processBusiness(Payload payload) {
        if (payload.attemptId != null) {
            generationService.executeGeneration(payload.jobId(), payload.attemptId);
        }
    }

    @Override
    protected void markCompleted(Payload payload) {
        // The generation service commits the questions and final status together.
    }

    @Override
    protected void markFailed(Payload payload, String error) {
        if (payload.attemptId != null) {
            stateService.failAttempt(payload.jobId(), payload.attemptId, error);
        } else {
            stateService.failPending(payload.jobId(), error);
        }
    }

    @Override
    protected String truncateError(String error) {
        return "题目生成失败，请稍后重试";
    }

    @Override
    protected void retryMessage(Payload payload, int retryCount) {
        if (payload.attemptId != null && !stateService.requeue(payload.jobId(), payload.attemptId)) {
            return;
        }
        payload.attemptId = null;
        try {
            boolean queued = redisService().streamAdd(streamKey(),
                    Map.of("jobId", payload.jobId().toString(),
                            AsyncTaskStreamConstants.FIELD_RETRY_COUNT, Integer.toString(retryCount)),
                    AsyncTaskStreamConstants.STREAM_MAX_LEN) != null;
            if (queued) return;
        } catch (RuntimeException error) {
            log.warn("题目生成重试任务投递失败: jobId={}, errorType={}",
                    payload.jobId(), error.getClass().getSimpleName());
        }
        stateService.failPending(payload.jobId(), "重试任务入队失败，请重新提交");
    }

    static final class Payload {
        private final Long jobId;
        private String attemptId;

        private Payload(Long jobId) {
            this.jobId = jobId;
        }

        private Long jobId() {
            return jobId;
        }
    }
}
