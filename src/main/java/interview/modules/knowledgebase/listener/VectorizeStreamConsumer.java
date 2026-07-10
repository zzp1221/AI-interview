package interview.modules.knowledgebase.listener;

import interview.common.async.AbstractStreamConsumer;
import interview.common.constant.AsyncTaskStreamConstants;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.infrastructure.redis.RedisService;
import interview.modules.knowledgebase.model.KnowledgeBaseEntity;
import interview.modules.knowledgebase.model.VectorStatus;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import interview.modules.knowledgebase.service.KnowledgeBaseParseService;
import interview.modules.knowledgebase.service.KnowledgeBaseVectorService;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.stream.StreamMessageId;
import org.springframework.stereotype.Component;

import java.util.Map;
@Slf4j
@Component
public class VectorizeStreamConsumer extends AbstractStreamConsumer<VectorizeStreamConsumer.VectorizePayload> {
    private final KnowledgeBaseVectorService vectorService;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeBaseParseService parseService;

    protected VectorizeStreamConsumer(
            RedisService redisService,
            KnowledgeBaseVectorService vectorService,
            KnowledgeBaseRepository knowledgeBaseRepository,
            KnowledgeBaseParseService parseService) {
        super(redisService);
        this.vectorService = vectorService;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.parseService = parseService;
    }

    static final class VectorizePayload {
        private final Long kbId;
        private boolean claimed;

        private VectorizePayload(Long kbId) {
            this.kbId = kbId;
        }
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
    protected String groupName() {
        return AsyncTaskStreamConstants.KB_VECTORIZE_GROUP_NAME;
    }

    @Override
    protected String consumerPrefix() {
        return AsyncTaskStreamConstants.KB_VECTORIZE_CONSUMER_PREFIX;
    }

    @Override
    protected String threadName() {
        return "vectorizeStreamConsumer";
    }


    @Override
    protected String payloadIdentifier(VectorizePayload payload) {
        return "kbId:" + payload.kbId;
    }

    @Override
    protected void markProcessing(VectorizePayload payload) {
        payload.claimed = knowledgeBaseRepository.transitionVectorStatus(
                payload.kbId, VectorStatus.PENDING, VectorStatus.PROCESSING, null) == 1;
    }

    @Override
    protected void processBusiness(VectorizePayload payload) {
        if (!payload.claimed) {
            return;
        }
        KnowledgeBaseEntity knowledgeBase = knowledgeBaseRepository.findById(payload.kbId).orElse(null);
        if (knowledgeBase == null) {
            return;
        }
        if (knowledgeBase.getStorageKey() == null || knowledgeBase.getStorageKey().isBlank()) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_PARSE_FAILED, "知识库原文件不可用");
        }
        String content = parseService.downloadAndParseContent(knowledgeBase.getStorageKey(), knowledgeBase.getOriginalFilename());
        if (content == null || content.isBlank()) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_PARSE_FAILED, "无法从原文件提取文本");
        }
        vectorService.vectorizeAndStore(payload.kbId, content);
    }

    @Override
    protected void markCompleted(VectorizePayload payload) {
        if (payload.claimed) {
            knowledgeBaseRepository.transitionVectorStatus(payload.kbId, VectorStatus.PROCESSING, VectorStatus.COMPLETED, null);
        }
    }

    @Override
    protected void markFailed(VectorizePayload payload, String error) {
        VectorStatus current = payload.claimed ? VectorStatus.PROCESSING : VectorStatus.PENDING;
        knowledgeBaseRepository.transitionVectorStatus(payload.kbId, current, VectorStatus.FAILED, truncateError(error));
    }

    @Override
    protected void retryMessage(VectorizePayload payload, int retryCount) {
        Long kbId = payload.kbId;
        if (payload.claimed && knowledgeBaseRepository.transitionVectorStatus(
                kbId, VectorStatus.PROCESSING, VectorStatus.PENDING, null) != 1) {
            return;
        }
        payload.claimed = false;
        try {
            Map<String,String> message = Map.of(
                    AsyncTaskStreamConstants.FIELD_KB_ID,kbId.toString(),
                    AsyncTaskStreamConstants.FIELD_RETRY_COUNT,String.valueOf(retryCount)
            );

            redisService().streamAdd(
                    streamKey(),
                    message,
                    AsyncTaskStreamConstants.STREAM_MAX_LEN
            );
            log.info("向量化任务已重新入队：kbId={},retryCount={}", kbId, retryCount);
        }catch (Exception e) {
            log.error("重试入队失败：kbId={},retryCount={}", kbId, retryCount, e);
            knowledgeBaseRepository.transitionVectorStatus(
                    kbId, VectorStatus.PENDING, VectorStatus.FAILED, "任务重试投递失败，请在管理页重试");
        }
    }

    @Override
    protected VectorizePayload parsePayload(StreamMessageId messageId, Map<String,String> data) {
        String kbIdStr = data.get(AsyncTaskStreamConstants.FIELD_KB_ID);
        if (kbIdStr == null) {
            log.warn("消息格式错误，跳过：messageId={}", messageId);
            return null;

        }
        try {
            return new VectorizePayload(Long.parseLong(kbIdStr));
        } catch (NumberFormatException error) {
            log.warn("知识库 ID 无效，跳过向量化任务: messageId={}", messageId);
            return null;
        }
    }

}
