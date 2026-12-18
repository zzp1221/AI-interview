package interview.modules.knowledgebase.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.knowledgebase.model.KnowledgeBaseEntity;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionDTO;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionEntity;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionStatus;
import interview.modules.knowledgebase.model.QuestionGenerationJobDTO;
import interview.modules.knowledgebase.model.QuestionGenerationJobEntity;
import interview.modules.knowledgebase.model.QuestionGenerationRequest;
import interview.modules.knowledgebase.model.QuestionGenerationStatus;
import interview.modules.knowledgebase.model.UpdateKnowledgeBaseQuestionRequest;
import interview.modules.knowledgebase.model.VectorStatus;
import interview.modules.knowledgebase.repository.KnowledgeBaseQuestionRepository;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import interview.modules.knowledgebase.repository.QuestionGenerationJobRepository;
import interview.modules.knowledgebase.listener.QuestionGenerationStreamProducer;
import interview.infrastructure.redis.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseQuestionService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeBaseQuestionRepository questionRepository;
    private final QuestionGenerationJobRepository jobRepository;
    private final QuestionGenerationStateService stateService;
    private final QuestionGenerationStreamProducer producer;
    private final RedisService redisService;
    private final ObjectMapper objectMapper;

    public QuestionGenerationJobDTO submitGeneration(Long knowledgeBaseId, Long userId,
                                                      QuestionGenerationRequest request) {
        String difficulty = normalizeDifficulty(request.difficulty());
        QuestionGenerationJobEntity job = redisService.executeWithLock(
                "knowledgebase:question-generation:" + knowledgeBaseId,
                5, -1, TimeUnit.SECONDS,
                () -> stateService.prepare(knowledgeBaseId, userId, request.questionCount(), difficulty));
        producer.send(job.getId());
        return getGenerationJob(job.getId(), userId);
    }

    @Transactional(readOnly = true)
    public QuestionGenerationJobDTO getGenerationJob(Long jobId, Long userId) {
        return jobRepository.findByIdAndUserId(jobId, userId)
                .map(this::toJobDTO)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "题目生成任务不存在"));
    }

    @Transactional(readOnly = true)
    public QuestionGenerationJobDTO getLatestGenerationJob(Long knowledgeBaseId, Long userId) {
        requireOwnedKnowledgeBase(knowledgeBaseId, userId);
        return jobRepository.findFirstByKnowledgeBase_IdAndUserIdOrderByCreatedAtDesc(knowledgeBaseId, userId)
                .map(this::toJobDTO).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<KnowledgeBaseQuestionDTO> listQuestions(Long knowledgeBaseId, Long userId,
                                                        KnowledgeBaseQuestionStatus status,
                                                        String category, String keyword) {
        requireOwnedKnowledgeBase(knowledgeBaseId, userId);
        return questionRepository.findOwnedQuestions(knowledgeBaseId, userId, status,
                        trimToNull(category), trimToNull(keyword))
                .stream().map(this::toDTO).toList();
    }

    @Transactional(readOnly = true)
    public List<String> listCategories(Long knowledgeBaseId, Long userId) {
        requireOwnedKnowledgeBase(knowledgeBaseId, userId);
        return questionRepository.findOwnedCategories(knowledgeBaseId, userId, KnowledgeBaseQuestionStatus.PUBLISHED);
    }

    @Transactional
    public KnowledgeBaseQuestionDTO updateQuestion(Long questionId, Long userId,
                                                   UpdateKnowledgeBaseQuestionRequest request) {
        KnowledgeBaseQuestionEntity question = requireOwnedQuestion(questionId, userId);
        question.setQuestion(request.question().trim());
        question.setCategory(request.category().trim());
        question.setDifficulty(normalizeDifficulty(request.difficulty()));
        question.setReferenceAnswer(trimToNull(request.referenceAnswer()));
        return toDTO(question);
    }

    @Transactional
    public KnowledgeBaseQuestionDTO updateStatus(Long questionId, Long userId, KnowledgeBaseQuestionStatus status) {
        KnowledgeBaseQuestionEntity question = requireOwnedQuestion(questionId, userId);
        if (status == KnowledgeBaseQuestionStatus.PUBLISHED && question.getQuestion().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "题目内容不能为空");
        }
        question.setStatus(status);
        return toDTO(question);
    }

    @Transactional
    public void deleteQuestion(Long questionId, Long userId) {
        questionRepository.delete(requireOwnedQuestion(questionId, userId));
    }

    private KnowledgeBaseEntity requireOwnedKnowledgeBase(Long id, Long userId) {
        return knowledgeBaseRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在"));
    }

    private KnowledgeBaseQuestionEntity requireOwnedQuestion(Long id, Long userId) {
        return questionRepository.findByIdAndKnowledgeBase_UserId(id, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "题目不存在"));
    }

    private KnowledgeBaseQuestionDTO toDTO(KnowledgeBaseQuestionEntity question) {
        return new KnowledgeBaseQuestionDTO(
                question.getId(), question.getKnowledgeBase().getId(), question.getKnowledgeBase().getName(),
                question.getCategory(), question.getDifficulty(), question.getQuestion(),
                question.getReferenceAnswer(), readKeyPoints(question.getKeyPointsJson()),
                limitSourceContext(question.getSourceContext()), question.getStatus(),
                question.getCreatedAt(), question.getUpdatedAt());
    }

    private List<String> readKeyPoints(String value) {
        if (value == null || value.isBlank()) return List.of();
        try {
            return objectMapper.readValue(value, STRING_LIST);
        } catch (JacksonException error) {
            log.warn("知识库题目要点格式无效");
            return List.of();
        }
    }

    private QuestionGenerationJobDTO toJobDTO(QuestionGenerationJobEntity job) {
        return new QuestionGenerationJobDTO(job.getId(), job.getKnowledgeBase().getId(), job.getStatus(),
                job.getQuestionCount(), job.getGeneratedCount(), job.getErrorMessage(), job.getUpdatedAt());
    }

    private static String normalizeDifficulty(String value) {
        String difficulty = value == null || value.isBlank() ? "mid" : value.trim().toLowerCase(Locale.ROOT);
        if (!List.of("junior", "mid", "senior").contains(difficulty)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "题目难度不合法");
        }
        return difficulty;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String limitSourceContext(String value) {
        if (value == null || value.length() <= 1200) return value;
        return value.substring(0, 1200) + "…";
    }
}
