package interview.modules.knowledgebase.listener;

import interview.common.async.AbstractStreamProducer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.infrastructure.redis.RedisService;
import interview.modules.knowledgebase.service.QuestionGenerationStateService;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class QuestionGenerationStreamProducer extends AbstractStreamProducer<Long> {
    static final String STREAM_KEY = "knowledgebase:question-generation:stream";

    private final QuestionGenerationStateService stateService;

    public QuestionGenerationStreamProducer(RedisService redisService, QuestionGenerationStateService stateService) {
        super(redisService);
        this.stateService = stateService;
    }

    public boolean send(Long jobId) {
        return trySendTask(jobId);
    }

    @Override
    protected String taskDisplayName() {
        return "知识库题目生成";
    }

    @Override
    protected String streamKey() {
        return STREAM_KEY;
    }

    @Override
    protected Map<String, String> buildMessage(Long jobId) {
        return Map.of("jobId", jobId.toString(), AsyncTaskStreamConstants.FIELD_RETRY_COUNT, "0");
    }

    @Override
    protected String payloadIdentifier(Long jobId) {
        return "jobId=" + jobId;
    }

    @Override
    protected void onSendFailed(Long jobId, String error) {
        stateService.failPending(jobId, "任务入队失败，请重新提交");
    }
}
