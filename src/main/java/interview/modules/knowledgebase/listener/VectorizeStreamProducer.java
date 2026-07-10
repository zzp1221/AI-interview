package interview.modules.knowledgebase.listener;

import interview.common.async.AbstractStreamProducer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.infrastructure.redis.RedisService;
import interview.modules.knowledgebase.model.VectorStatus;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 向量化任务生产者
 * 负责发送向量化任务到 Redis Stream
 */
@Slf4j
@Component
public class VectorizeStreamProducer extends AbstractStreamProducer<VectorizeStreamProducer.VectorizeTaskPayload> {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    record VectorizeTaskPayload(Long kbId) {}

    public VectorizeStreamProducer(RedisService redisService, KnowledgeBaseRepository knowledgeBaseRepository) {
        super(redisService);
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    /**
     * 发送向量化任务到 Redis Stream
     *
     * @param kbId    知识库ID
     */
    public boolean sendVectorizeTask(Long kbId) {
        return trySendTask(new VectorizeTaskPayload(kbId));
    }

    @Override
    protected String taskDisplayName() {
        return "向量化";
    }

    @Override
    protected String streamKey() {
        return AsyncTaskStreamConstants.KB_VECTORIZE_STREAM_KEY;
    }

    @Override
    protected Map<String, String> buildMessage(VectorizeTaskPayload payload) {
        return Map.of(
                AsyncTaskStreamConstants.FIELD_KB_ID, payload.kbId().toString(),
                AsyncTaskStreamConstants.FIELD_RETRY_COUNT, "0"
        );
    }

    @Override
    protected String payloadIdentifier(VectorizeTaskPayload payload) {
        return "kbId=" + payload.kbId();
    }

    @Override
    protected void onSendFailed(VectorizeTaskPayload payload, String error) {
        knowledgeBaseRepository.transitionVectorStatus(
                payload.kbId(), VectorStatus.PENDING, VectorStatus.FAILED, "任务投递失败，请在管理页重试");
    }
}

