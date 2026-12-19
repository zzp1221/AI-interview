package interview.modules.interview.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.infrastructure.redis.InterviewSessionCache;
import interview.infrastructure.redis.InterviewSessionCache.CachedSession;
import interview.infrastructure.redis.RedisService;
import interview.infrastructure.redis.RedisService.LockedOperation;
import interview.modules.interview.listener.EvaluateStreamProducer;
import interview.modules.interview.model.*;
import interview.modules.interview.model.InterviewSessionDTO.SessionStatus;
import interview.modules.interview.skill.InterviewSkillService;
import interview.modules.interview.skill.InterviewSkillService.CategoryDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 面试会话管理服务
 * 管理面试会话的生命周期，使用 Redis 缓存会话状态
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewSessionService {

    private final InterviewQuestionService questionService;
    private final AnswerEvaluationService evaluationService;
    private final InterviewPersistenceService persistenceService;
    private final InterviewSessionCache sessionCache;
    private final ObjectMapper objectMapper;
    private final EvaluateStreamProducer evaluateStreamProducer;
    private final InterviewSkillService interviewSkillService;
    private final RedisService redisService;

    /**
     * 创建新的面试会话
     * 注意：如果已有未完成的会话，不会创建新的，而是返回现有会话
     * 前端应该先调用 findUnfinishedSession 检查，或者使用 forceCreate 参数强制创建
     */
    public InterviewSessionDTO createSession(CreateInterviewRequest request) {
        return redisService.executeWithLock("interview:create:" + request.resumeId(), 5, -1,
            TimeUnit.SECONDS, () -> createSessionForResume(request));
    }

    private InterviewSessionDTO createSessionForResume(CreateInterviewRequest request) {
        String sessionId = request.requestId() == null
            ? UUID.randomUUID().toString().replace("-", "").substring(0, 16)
            : UUID.nameUUIDFromBytes((request.resumeId() + ":" + request.requestId())
                .getBytes(StandardCharsets.UTF_8)).toString();

        if (request.requestId() != null && persistenceService.findBySessionId(sessionId).isPresent()) {
            return getSession(sessionId);
        }

        if (!Boolean.TRUE.equals(request.forceCreate())) {
            Optional<InterviewSessionDTO> unfinishedOpt = findUnfinishedSession(request.resumeId());
            if (unfinishedOpt.isPresent()) {
                log.info("检测到未完成的面试会话，返回现有会话: resumeId={}, sessionId={}",
                    request.resumeId(), unfinishedOpt.get().sessionId());
                return unfinishedOpt.get();
            }
        }

        log.info("创建新面试会话: {}, 题目数量: {}, resumeId: {}",
            sessionId, request.questionCount(), request.resumeId());

        List<String> historicalQuestions = persistenceService.getHistoricalQuestionsByResumeId(request.resumeId());

        // 生成面试问题
        List<CategoryDTO> categories = resolveCategories(request);
        List<InterviewQuestionDTO> questions = questionService.generateQuestions(
            request.resumeText(),
            request.questionCount(),
            historicalQuestions,
            buildSkillContext(request, categories),
            categories,
            request.difficulty()
        );

        persistenceService.saveSession(sessionId, request.resumeId(), questions.size(), questions);
        return getSession(sessionId);
    }

    /** Starts a durable text session with a snapshot of published knowledge-base questions. */
    public InterviewSessionDTO createQuestionBankSession(Long userId, Long resumeId, Long knowledgeBaseId,
                                                         UUID requestId, Supplier<List<InterviewQuestionDTO>> questions) {
        persistenceService.requireUserResume(resumeId, userId);
        String sessionId = UUID.nameUUIDFromBytes(("knowledgebase:" + userId + ":" + resumeId + ":"
                + knowledgeBaseId + ":" + requestId).getBytes(StandardCharsets.UTF_8)).toString();
        return redisService.executeWithLock("interview:create:" + resumeId, 5, -1, TimeUnit.SECONDS, () -> {
            if (persistenceService.findBySessionId(sessionId).isEmpty()) {
                List<InterviewQuestionDTO> selected = questions.get();
                if (selected.isEmpty()) {
                    throw new BusinessException(ErrorCode.BAD_REQUEST, "请至少选择一道已发布题目");
                }
                persistenceService.saveSession(sessionId, resumeId, selected.size(), selected);
            }
            return getSession(sessionId);
        });
    }

    /**
     * 获取会话信息（优先从缓存获取，缓存未命中则从数据库恢复）
     */
    public InterviewSessionDTO getSession(String sessionId) {
        return toDTO(sessionCache.getSession(sessionId)
            .orElseGet(() -> withSessionLock(sessionId, () -> getOrRestoreSession(sessionId))));
    }

    /**
     * 查找并恢复未完成的面试会话
     */
    public Optional<InterviewSessionDTO> findUnfinishedSession(Long resumeId) {
        return persistenceService.findUnfinishedSession(resumeId)
            .map(entity -> getSession(entity.getSessionId()))
            .filter(session -> session.status() == SessionStatus.CREATED || session.status() == SessionStatus.IN_PROGRESS);
    }

    private <T> T withSessionLock(String sessionId, LockedOperation<T> operation) {
        return redisService.executeWithLock("interview:progress:" + sessionId, 5, -1, TimeUnit.SECONDS, operation);
    }

    /**
     * 从实体恢复会话并缓存到 Redis
     */
    private CachedSession restoreSessionFromEntity(InterviewSessionEntity entity) {
        try {
            // 解析问题列表
            List<InterviewQuestionDTO> questions = objectMapper.readValue(
                entity.getQuestionsJson(),
                new TypeReference<>() {}
            );

            // 恢复已保存的答案
            List<InterviewAnswerEntity> answers = persistenceService.findAnswersBySessionId(entity.getSessionId());
            for (InterviewAnswerEntity answer : answers) {
                int index = answer.getQuestionIndex();
                if (index >= 0 && index < questions.size()) {
                    InterviewQuestionDTO question = questions.get(index);
                    questions.set(index, question.withAnswer(answer.getUserAnswer()));
                }
            }

            SessionStatus status = convertStatus(entity.getStatus());

            CachedSession restored = new CachedSession(
                entity.getSessionId(),
                entity.getResume().getResumeText(),
                entity.getResume().getId(),
                questions,
                entity.getCurrentQuestionIndex(),
                status,
                objectMapper
            );
            cacheProgress(restored, questions, restored.getCurrentIndex(), status);
            return restored;
        } catch (Exception e) {
            throw new BusinessException("恢复面试会话失败", e);
        }
    }

    private SessionStatus convertStatus(InterviewSessionEntity.SessionStatus status) {
        return switch (status) {
            case CREATED -> SessionStatus.CREATED;
            case IN_PROGRESS -> SessionStatus.IN_PROGRESS;
            case COMPLETED -> SessionStatus.COMPLETED;
            case EVALUATED -> SessionStatus.EVALUATED;
        };
    }

    /**
     * 获取当前问题的响应（包含完成状态）
     */
    public Map<String, Object> getCurrentQuestionResponse(String sessionId) {
        InterviewQuestionDTO question = getCurrentQuestion(sessionId);
        if (question == null) {
            return Map.of(
                "completed", true,
                "message", "所有问题已回答完毕"
            );
        }
        return Map.of(
            "completed", false,
            "question", question.withoutReference()
        );
    }

    /**
     * 获取当前问题
     */
    public InterviewQuestionDTO getCurrentQuestion(String sessionId) {
        return withSessionLock(sessionId, () -> readCurrentQuestion(sessionId));
    }

    private InterviewQuestionDTO readCurrentQuestion(String sessionId) {
        CachedSession session = getOrRestoreSession(sessionId);
        List<InterviewQuestionDTO> questions = session.getQuestions(objectMapper);

        if (isCompleted(session) || session.getCurrentIndex() >= questions.size()) {
            return null;
        }

        if (session.getStatus() == SessionStatus.CREATED) {
            sessionCache.invalidateProgress(sessionId);
            persistenceService.startSession(sessionId);
            cacheProgress(session, questions, session.getCurrentIndex(), SessionStatus.IN_PROGRESS);
        }

        return questions.get(session.getCurrentIndex());
    }

    /**
     * 提交答案（并进入下一题）
     * 如果是最后一题，自动触发异步评估
     */
    public SubmitAnswerResponse submitAnswer(SubmitAnswerRequest request) {
        return withSessionLock(request.sessionId(), () -> writeAnswer(request, true));
    }

    /**
     * 暂存答案（不进入下一题）
     */
    public void saveAnswer(SubmitAnswerRequest request) {
        withSessionLock(request.sessionId(), () -> writeAnswer(request, false));
    }

    private SubmitAnswerResponse writeAnswer(SubmitAnswerRequest request, boolean advance) {
        CachedSession session = getOrRestoreSession(request.sessionId());
        List<InterviewQuestionDTO> questions = session.getQuestions(objectMapper);

        int index = request.questionIndex();
        if (index < 0 || index >= questions.size()) {
            throw new BusinessException(ErrorCode.INTERVIEW_QUESTION_NOT_FOUND, "无效的问题索引: " + index);
        }
        if (isCompleted(session)) {
            throw new BusinessException(ErrorCode.INTERVIEW_ALREADY_COMPLETED);
        }
        if (index != session.getCurrentIndex()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "面试进度已变化，请刷新后继续");
        }

        int nextIndex = advance ? index + 1 : index;
        boolean completed = nextIndex == questions.size();
        InterviewQuestionDTO question = questions.get(index);

        // 缓存回填使用同一把锁。进程在数据库提交后退出时，后续读取会恢复已提交的进度。
        sessionCache.invalidateProgress(request.sessionId());
        persistenceService.saveProgress(request, question, nextIndex, completed);
        questions.set(index, question.withAnswer(request.answer()));
        cacheProgress(session, questions, nextIndex, completed ? SessionStatus.COMPLETED : SessionStatus.IN_PROGRESS);
        if (completed) {
            evaluateStreamProducer.sendEvaluateTask(request.sessionId());
        }
        return new SubmitAnswerResponse(!completed, completed ? null : questions.get(nextIndex).withoutReference(),
            nextIndex, questions.size());
    }

    /**
     * 提前交卷（触发异步评估）
     */
    public void completeInterview(String sessionId) {
        withSessionLock(sessionId, () -> {
            CachedSession session = getOrRestoreSession(sessionId);
            if (!isCompleted(session)) {
                sessionCache.invalidateProgress(sessionId);
                persistenceService.completeSession(sessionId);
                cacheProgress(session, session.getQuestions(objectMapper), session.getCurrentIndex(), SessionStatus.COMPLETED);
                evaluateStreamProducer.sendEvaluateTask(sessionId);
            }
            return null;
        });
    }

    private boolean isCompleted(CachedSession session) {
        return session.getStatus() == SessionStatus.COMPLETED || session.getStatus() == SessionStatus.EVALUATED;
    }

    private void cacheProgress(CachedSession session, List<InterviewQuestionDTO> questions, int index, SessionStatus status) {
        try {
            sessionCache.saveProgress(session, questions, index, status);
        } catch (Exception e) {
            log.warn("面试进度已落库，缓存写入失败: sessionId={}", session.getSessionId(), e);
        }
    }

    // 调用方需持有会话锁，以免恢复的记录覆盖正在提交的答案。
    private CachedSession getOrRestoreSession(String sessionId) {
        // 1. 尝试从 Redis 缓存获取
        Optional<CachedSession> cachedOpt = sessionCache.getSession(sessionId);
        if (cachedOpt.isPresent()) {
            // 读取即续期，保持“活跃会话”在面试过程中不被 Redis 过期清理。
            // 刷新 TTL
            sessionCache.refreshSessionTTL(sessionId);
            return cachedOpt.get();
        }

        // 2. 缓存未命中，从数据库恢复
        InterviewSessionEntity entity = persistenceService.findBySessionIdWithResume(sessionId)
            .orElseThrow(() -> new BusinessException(ErrorCode.INTERVIEW_SESSION_NOT_FOUND));
        return restoreSessionFromEntity(entity);
    }

    /**
     * 生成评估报告
     */
    public InterviewReportDTO generateReport(String sessionId) {
        CachedSession session = sessionCache.getSession(sessionId)
            .orElseGet(() -> withSessionLock(sessionId, () -> getOrRestoreSession(sessionId)));

        if (!isCompleted(session)) {
            throw new BusinessException(ErrorCode.INTERVIEW_NOT_COMPLETED, "面试尚未完成，无法生成报告");
        }

        log.info("生成面试报告: {}", sessionId);

        List<InterviewQuestionDTO> questions = session.getQuestions(objectMapper);

        InterviewReportDTO report = evaluationService.evaluateInterview(
            sessionId,
            session.getResumeText(),
            questions
        );

        persistenceService.saveReport(sessionId, report);
        cacheProgress(session, questions, session.getCurrentIndex(), SessionStatus.EVALUATED);

        return report;
    }

    public void deleteSession(String sessionId) {
        withSessionLock(sessionId, () -> {
            sessionCache.invalidateProgress(sessionId);
            persistenceService.deleteSessionBySessionId(sessionId);
            return null;
        });
    }

    /**
     * 将缓存会话转换为 DTO
     */
    private InterviewSessionDTO toDTO(CachedSession session) {
        List<InterviewQuestionDTO> questions = session.getQuestions(objectMapper);
        return new InterviewSessionDTO(
            session.getSessionId(),
            session.getResumeText(),
            questions.size(),
            session.getCurrentIndex(),
            questions.stream().map(InterviewQuestionDTO::withoutReference).toList(),
            session.getStatus()
        );
    }

    private List<CategoryDTO> resolveCategories(CreateInterviewRequest request) {
        if (request.skillId() == null || request.skillId().isBlank()) {
            return List.of();
        }
        if (!InterviewSkillService.CUSTOM_SKILL_ID.equals(request.skillId())) {
            return interviewSkillService.getSkill(request.skillId()).categories();
        }
        if (request.customCategories() == null) {
            return List.of();
        }
        return request.customCategories().stream()
            .filter(category -> category != null && category.label() != null && !category.label().isBlank())
            .limit(7)
            .map(category -> new CategoryDTO(category.key(), category.label(), category.priority(),
                interviewSkillService.findReference(category.key(), category.ref()), true))
            .toList();
    }

    private String buildSkillContext(CreateInterviewRequest request, List<CategoryDTO> categories) {
        StringBuilder context = new StringBuilder();
        if (InterviewSkillService.CUSTOM_SKILL_ID.equals(request.skillId())) {
            context.append("方向: 自定义JD面试");
            if (request.jdText() != null && !request.jdText().isBlank()) {
                context.append("\n职位描述:\n").append(request.jdText(), 0, Math.min(1000, request.jdText().length()));
            }
        } else if (request.skillId() != null && !request.skillId().isBlank()) {
            InterviewSkillService.SkillDTO skill = interviewSkillService.getSkill(request.skillId());
            context.append("方向: ").append(skill.name()).append("\n说明: ").append(skill.description());
        }
        String references = categories.stream()
            .map(CategoryDTO::ref)
            .filter(java.util.Objects::nonNull)
            .distinct()
            .map(interviewSkillService::referenceContent)
            .filter(content -> !content.isBlank())
            .map(content -> content.substring(0, Math.min(content.length(), 1000)))
            .collect(Collectors.joining("\n\n"));
        if (!references.isBlank()) {
            context.append("\n参考知识点:\n").append(references);
        }
        return context.isEmpty() ? "基于简历项目经历" : context.toString();
    }
}
