package interview.modules.knowledgebase.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.interview.model.InterviewQuestionDTO;
import interview.modules.interview.model.InterviewSessionDTO;
import interview.modules.interview.service.InterviewSessionService;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionEntity;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionStatus;
import interview.modules.knowledgebase.model.StartKnowledgeBasePracticeRequest;
import interview.modules.knowledgebase.repository.KnowledgeBaseQuestionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBasePracticeService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

    private final KnowledgeBaseQuestionRepository questionRepository;
    private final InterviewSessionService interviewSessionService;
    private final ObjectMapper objectMapper;

    public InterviewSessionDTO start(Long knowledgeBaseId, Long userId, StartKnowledgeBasePracticeRequest request) {
        List<Long> ids = request.questionIds().stream().distinct().toList();
        return interviewSessionService.createQuestionBankSession(userId, request.resumeId(), knowledgeBaseId,
                request.requestId(), () -> buildQuestionSet(knowledgeBaseId, userId, ids));
    }

    private List<InterviewQuestionDTO> buildQuestionSet(Long knowledgeBaseId, Long userId, List<Long> ids) {
        Map<Long, KnowledgeBaseQuestionEntity> published = questionRepository
                .findByIdInAndKnowledgeBase_IdAndKnowledgeBase_UserIdAndStatus(
                        ids, knowledgeBaseId, userId, KnowledgeBaseQuestionStatus.PUBLISHED)
                .stream().collect(Collectors.toMap(KnowledgeBaseQuestionEntity::getId, Function.identity()));
        if (published.size() != ids.size()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分题目未发布或已不存在，请刷新题库后重试");
        }
        List<InterviewQuestionDTO> questions = new ArrayList<>(ids.size());
        for (Long id : ids) {
            KnowledgeBaseQuestionEntity question = published.get(id);
            questions.add(InterviewQuestionDTO.create(questions.size(), question.getQuestion(),
                    InterviewQuestionDTO.QuestionType.GENERAL, question.getCategory())
                    .withReference(question.getReferenceAnswer(), readKeyPoints(question)));
        }
        return questions;
    }

    private List<String> readKeyPoints(KnowledgeBaseQuestionEntity question) {
        String json = question.getKeyPointsJson();
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, STRING_LIST);
        } catch (JacksonException error) {
            log.warn("知识库题目要点格式无效: questionId={}", question.getId());
            return List.of();
        }
    }
}
