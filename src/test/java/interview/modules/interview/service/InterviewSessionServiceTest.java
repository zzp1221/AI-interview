package interview.modules.interview.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.infrastructure.redis.InterviewSessionCache;
import interview.infrastructure.redis.InterviewSessionCache.CachedSession;
import interview.infrastructure.redis.RedisService;
import interview.infrastructure.redis.RedisService.LockedOperation;
import interview.modules.interview.listener.EvaluateStreamProducer;
import interview.modules.interview.model.CreateInterviewRequest;
import interview.modules.interview.model.InterviewQuestionDTO;
import interview.modules.interview.model.InterviewSessionDTO.SessionStatus;
import interview.modules.interview.model.InterviewSessionEntity;
import interview.modules.interview.model.SubmitAnswerRequest;
import interview.modules.interview.skill.InterviewSkillService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InterviewSessionServiceTest {

    private static final String SESSION_ID = "session";
    private static final InterviewQuestionDTO FIRST = InterviewQuestionDTO.create(
        0, "第一题", InterviewQuestionDTO.QuestionType.PROJECT, "项目经历");
    private static final InterviewQuestionDTO SECOND = InterviewQuestionDTO.create(
        1, "第二题", InterviewQuestionDTO.QuestionType.GENERAL, "工程实践");

    private final InterviewQuestionService questionService = mock(InterviewQuestionService.class);
    private final InterviewPersistenceService persistence = mock(InterviewPersistenceService.class);
    private final InterviewSessionCache cache = mock(InterviewSessionCache.class);
    private final EvaluateStreamProducer producer = mock(EvaluateStreamProducer.class);
    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private final InterviewSessionService sessions;

    InterviewSessionServiceTest() {
        RedisService redis = mock(RedisService.class);
        when(redis.executeWithLock(anyString(), anyLong(), anyLong(), any(), any())).thenAnswer(
            invocation -> invocation.<LockedOperation<?>>getArgument(4).execute());
        sessions = new InterviewSessionService(questionService, mock(AnswerEvaluationService.class),
            persistence, cache, objectMapper, producer, mock(InterviewSkillService.class), redis);
    }

    @Test
    void publishesFinalProgressOnlyAfterPersistence() {
        CachedSession session = cacheAt(1);
        SubmitAnswerRequest request = new SubmitAnswerRequest(SESSION_ID, 1, "最终答案");

        var result = sessions.submitAnswer(request);

        assertThat(result.hasNextQuestion()).isFalse();
        assertThat(result.currentIndex()).isEqualTo(2);
        var ordered = inOrder(cache, persistence, producer);
        ordered.verify(cache).invalidateProgress(SESSION_ID);
        ordered.verify(persistence).saveProgress(request, SECOND, 2, true);
        ordered.verify(cache).saveProgress(session, List.of(FIRST, SECOND.withAnswer("最终答案")),
            2, SessionStatus.COMPLETED);
        ordered.verify(producer).sendEvaluateTask(SESSION_ID);
    }

    @Test
    void databaseFailureDoesNotAdvanceCacheOrQueueEvaluation() {
        cacheAt(1);
        SubmitAnswerRequest request = new SubmitAnswerRequest(SESSION_ID, 1, "最终答案");
        doThrow(new IllegalStateException("write failed")).when(persistence).saveProgress(request, SECOND, 2, true);

        assertThatThrownBy(() -> sessions.submitAnswer(request)).isInstanceOf(IllegalStateException.class);

        var ordered = inOrder(cache, persistence);
        ordered.verify(cache).invalidateProgress(SESSION_ID);
        ordered.verify(persistence).saveProgress(request, SECOND, 2, true);
        ordered.verifyNoMoreInteractions();
        verifyNoInteractions(producer);
    }

    @Test
    void staleDraftCannotOverwriteSubmittedAnswer() {
        cacheAt(1);

        assertThatThrownBy(() -> sessions.saveAnswer(new SubmitAnswerRequest(SESSION_ID, 0, "旧草稿")))
            .isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getCode()).isEqualTo(ErrorCode.BAD_REQUEST.getCode()));
        verifyNoInteractions(persistence, producer);
    }

    @Test
    void retryReusesCreatedSessionEvenWhenForceCreateIsTrue() {
        CreateInterviewRequest request = new CreateInterviewRequest(
            "简历", 3, 42L, true, null, null, null, null, UUID.randomUUID());
        when(persistence.findBySessionId(anyString())).thenReturn(Optional.of(new InterviewSessionEntity()));
        CachedSession cached = new CachedSession(SESSION_ID, "简历", 42L, List.of(FIRST),
            0, SessionStatus.CREATED, objectMapper);
        when(cache.getSession(anyString())).thenReturn(Optional.of(cached));

        assertThat(sessions.createSession(request).sessionId()).isEqualTo(SESSION_ID);
        verifyNoInteractions(questionService);
    }

    private CachedSession cacheAt(int index) {
        CachedSession session = new CachedSession(SESSION_ID, "简历", 42L, List.of(FIRST, SECOND),
            index, SessionStatus.IN_PROGRESS, objectMapper);
        when(cache.getSession(SESSION_ID)).thenReturn(Optional.of(session));
        return session;
    }
}
