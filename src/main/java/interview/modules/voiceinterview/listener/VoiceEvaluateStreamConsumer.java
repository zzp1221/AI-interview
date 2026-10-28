package interview.modules.voiceinterview.listener;

import interview.common.async.AbstractStreamConsumer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.common.model.AsyncTaskStatus;
import interview.infrastructure.redis.RedisService;
import interview.modules.voiceinterview.service.VoiceInterviewEvaluationService;
import interview.modules.voiceinterview.service.VoiceInterviewService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.util.Map;

@Slf4j
@Component
public class VoiceEvaluateStreamConsumer extends AbstractStreamConsumer<VoiceEvaluateStreamConsumer.VoiceEvaluatePayload> {

    private final VoiceInterviewService voiceInterviewService;
    private final VoiceInterviewEvaluationService evaluationService;

    public VoiceEvaluateStreamConsumer(RedisService redisService,
                                       VoiceInterviewService voiceInterviewService,
                                       VoiceInterviewEvaluationService evaluationService) {
        super(redisService);
        this.voiceInterviewService = voiceInterviewService;
        this.evaluationService = evaluationService;
    }

    record VoiceEvaluatePayload(Long sessionId) {}

    @Override
    protected String taskDisplayName() {
        return "语音面试评估";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.VOICE_EVALUATE_STREAM_KEY;
    }

    @Override
    protected String groupName() {
        return AsyncTaskStreamConstants.VOICE_EVALUATE_GROUP_NAME;
    }

    @Override
    protected String consumerPrefix() {
        return AsyncTaskStreamConstants.VOICE_EVALUATE_CONSUMER_PREFIX;
    }

    @Override
    protected String threadName() {
        return "voice-evaluate-consumer";
    }

    @Override
    protected VoiceEvaluatePayload parsePayload(StreamMessageId messageId, Map<String, String> data) {
        String sessionId = data.get(AsyncTaskStreamConstants.FIELD_VOICE_SESSION_ID);
        if (sessionId == null || sessionId.isBlank()) {
            log.warn("语音评估消息格式错误，跳过: messageId={}", messageId);
            return null;
        }
        try {
            return new VoiceEvaluatePayload(Long.parseLong(sessionId));
        } catch (NumberFormatException e) {
            log.warn("语音评估消息sessionId格式错误: messageId={}, sessionId={}", messageId, sessionId);
            return null;
        }
    }

    @Override
    protected String payloadIdentifier(VoiceEvaluatePayload payload) {
        return "voiceSessionId=" + payload.sessionId();
    }

    @Override
    protected void markProcessing(VoiceEvaluatePayload payload) {
        voiceInterviewService.updateEvaluateStatus(payload.sessionId(), AsyncTaskStatus.PROCESSING, null);
    }

    @Override
    protected void processBusiness(VoiceEvaluatePayload payload) {
        evaluationService.generateEvaluation(payload.sessionId());
    }

    @Override
    protected void markCompleted(VoiceEvaluatePayload payload) {
        voiceInterviewService.updateEvaluateStatus(payload.sessionId(), AsyncTaskStatus.COMPLETED, null);
    }

    @Override
    protected void markFailed(VoiceEvaluatePayload payload, String error) {
        voiceInterviewService.updateEvaluateStatus(payload.sessionId(), AsyncTaskStatus.FAILED, error);
    }

    @Override
    protected void retryMessage(VoiceEvaluatePayload payload, int retryCount) {
        try {
            Map<String, String> message = Map.of(
                    AsyncTaskStreamConstants.FIELD_VOICE_SESSION_ID, String.valueOf(payload.sessionId()),
                    AsyncTaskStreamConstants.FIELD_RETRY_COUNT, String.valueOf(retryCount)
            );
            redisService().streamAdd(
                    AsyncTaskStreamConstants.VOICE_EVALUATE_STREAM_KEY,
                    message,
                    AsyncTaskStreamConstants.STREAM_MAX_LEN
            );
            log.info("语音评估任务已重新入队: sessionId={}, retryCount={}", payload.sessionId(), retryCount);
        } catch (Exception e) {
            log.error("语音评估重试入队失败: sessionId={}, error={}", payload.sessionId(), e.getMessage(), e);
            voiceInterviewService.updateEvaluateStatus(
                    payload.sessionId(),
                    AsyncTaskStatus.FAILED,
                    truncateError("重试入队失败: " + e.getMessage())
            );
        }
    }
}
