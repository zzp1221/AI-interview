package interview.modules.knowledgebase.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.knowledgebase.model.KnowledgeBaseEntity;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionEntity;
import interview.modules.knowledgebase.model.QuestionGenerationJobEntity;
import interview.modules.knowledgebase.model.QuestionGenerationStatus;
import interview.modules.knowledgebase.model.VectorStatus;
import interview.modules.knowledgebase.repository.KnowledgeBaseQuestionRepository;
import interview.modules.knowledgebase.repository.QuestionGenerationJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class QuestionGenerationStateService {
    private static final List<QuestionGenerationStatus> ACTIVE = List.of(
            QuestionGenerationStatus.PENDING, QuestionGenerationStatus.PROCESSING);

    private final KnowledgeBaseQuestionRepository questionRepository;
    private final QuestionGenerationJobRepository jobRepository;
    private final EntityManager entityManager;

    @Transactional
    public QuestionGenerationJobEntity prepare(Long knowledgeBaseId, Long userId, int count, String difficulty) {
        KnowledgeBaseEntity knowledgeBase = entityManager.find(
                KnowledgeBaseEntity.class, knowledgeBaseId, LockModeType.PESSIMISTIC_WRITE);
        if (knowledgeBase == null || !userId.equals(knowledgeBase.getUserId())) {
            throw new BusinessException(ErrorCode.KNOWLEDGE_BASE_NOT_FOUND, "知识库不存在");
        }
        if (knowledgeBase.getVectorStatus() != VectorStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "知识库向量化完成后才能生成题目");
        }
        if (jobRepository.existsByKnowledgeBase_IdAndStatusIn(knowledgeBaseId, ACTIVE)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该知识库已有题目生成任务正在运行");
        }

        QuestionGenerationJobEntity job = new QuestionGenerationJobEntity();
        job.setUserId(userId);
        job.setKnowledgeBase(knowledgeBase);
        job.setQuestionCount(count);
        job.setDifficulty(difficulty);
        return jobRepository.save(job);
    }

    @Transactional
    public boolean saveQuestionsAndComplete(Long jobId, String attemptId, List<KnowledgeBaseQuestionEntity> questions) {
        QuestionGenerationJobEntity job = jobRepository.findAttemptForUpdate(jobId,
                QuestionGenerationStatus.PROCESSING, attemptId).orElse(null);
        if (job == null) {
            return false;
        }
        if (!questions.isEmpty()) {
            questionRepository.saveAll(questions);
        }
        job.setGeneratedCount(questions.size());
        job.setStatus(QuestionGenerationStatus.COMPLETED);
        job.setAttemptId(null);
        job.setErrorMessage(null);
        return true;
    }

    @Transactional
    public String claim(Long jobId) {
        String attemptId = UUID.randomUUID().toString();
        int claimed = jobRepository.claim(jobId, QuestionGenerationStatus.PENDING,
                QuestionGenerationStatus.PROCESSING, attemptId, LocalDateTime.now());
        return claimed == 1 ? attemptId : null;
    }

    @Transactional
    public boolean requeue(Long jobId, String attemptId) {
        return jobRepository.closeAttempt(jobId, QuestionGenerationStatus.PROCESSING,
                QuestionGenerationStatus.PENDING, attemptId, null, LocalDateTime.now()) == 1;
    }

    @Transactional
    public boolean recover(Long jobId, QuestionGenerationStatus status, LocalDateTime cutoff) {
        LocalDateTime now = LocalDateTime.now();
        if (status == QuestionGenerationStatus.PROCESSING) {
            return jobRepository.recoverProcessing(jobId, status, QuestionGenerationStatus.PENDING, cutoff, now) == 1;
        }
        if (status == QuestionGenerationStatus.PENDING) {
            return jobRepository.touchPendingForRecovery(jobId, status, cutoff, now) == 1;
        }
        return false;
    }

    @Transactional(readOnly = true)
    public Optional<QuestionGenerationJobEntity> findById(Long jobId) {
        return jobRepository.findById(jobId);
    }

    @Transactional(readOnly = true)
    public List<QuestionGenerationJobEntity> findStale(QuestionGenerationStatus status,
                                                       LocalDateTime cutoff,
                                                       Pageable page) {
        return jobRepository.findByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(status, cutoff, page);
    }

    @Transactional
    public void failAttempt(Long jobId, String attemptId, String message) {
        jobRepository.closeAttempt(jobId, QuestionGenerationStatus.PROCESSING, QuestionGenerationStatus.FAILED,
                attemptId, message, LocalDateTime.now());
    }

    @Transactional
    public void failPending(Long jobId, String message) {
        jobRepository.closeAttempt(jobId, QuestionGenerationStatus.PENDING, QuestionGenerationStatus.FAILED,
                null, message, LocalDateTime.now());
    }
}
