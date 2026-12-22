package interview.modules.voiceinterview.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.interview.model.InterviewQuestionDTO;
import interview.modules.interview.model.InterviewReportDTO;
import interview.modules.interview.service.AnswerEvaluationService;
import interview.modules.voiceinterview.dto.VoiceEvaluationDetailDTO;
import interview.modules.voiceinterview.model.VoiceInterviewEvaluationEntity;
import interview.modules.voiceinterview.model.VoiceInterviewMessageEntity;
import interview.modules.voiceinterview.repository.VoiceInterviewEvaluationRepository;
import interview.modules.voiceinterview.repository.VoiceInterviewMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Slf4j
@RequiredArgsConstructor
public class VoiceInterviewEvaluationService {

    private final VoiceInterviewEvaluationRepository evaluationRepository;
    private final VoiceInterviewMessageRepository messageRepository;
    private final ObjectMapper objectMapper;
    private final AnswerEvaluationService answerEvaluationService;

    public VoiceEvaluationDetailDTO generateEvaluation(Long sessionId) {
        List<VoiceInterviewMessageEntity> messages = messageRepository.findBySessionIdOrderBySequenceNumAsc(sessionId);
        List<InterviewQuestionDTO> questions = new ArrayList<>();
        String previousQuestion = "请介绍你的相关经验。";
        for (VoiceInterviewMessageEntity msg : messages) {
            if (msg.getUserRecognizedText() != null && !msg.getUserRecognizedText().isBlank()) {
                questions.add(InterviewQuestionDTO.create(questions.size(), previousQuestion,
                        InterviewQuestionDTO.QuestionType.GENERAL, msg.getPhase() == null ? "综合" : msg.getPhase())
                        .withAnswer(msg.getUserRecognizedText()));
            }
            if (msg.getAiGeneratedText() != null && !msg.getAiGeneratedText().isBlank()) {
                previousQuestion = msg.getAiGeneratedText();
            }
        }
        VoiceEvaluationDetailDTO dto;
        if (questions.isEmpty()) {
            dto = new VoiceEvaluationDetailDTO(sessionId, 0, 0, "本次未形成有效语音问答。",
                    List.of(), List.of("先完成至少一轮有效问答"), List.of());
        } else {
            InterviewReportDTO report = answerEvaluationService.evaluateInterview("voice-" + sessionId, "", questions);
            Map<Integer, InterviewReportDTO.ReferenceAnswer> references = report.referenceAnswers().stream()
                    .collect(Collectors.toMap(InterviewReportDTO.ReferenceAnswer::questionIndex, Function.identity()));
            List<VoiceEvaluationDetailDTO.AnswerDetail> answers = report.questionDetails().stream().map(answer -> {
                InterviewReportDTO.ReferenceAnswer reference = references.get(answer.questionIndex());
                return new VoiceEvaluationDetailDTO.AnswerDetail(answer.questionIndex(), answer.question(),
                        answer.category(), answer.userAnswer(), answer.score(), answer.feedback(),
                        reference == null ? null : reference.referenceAnswer(),
                        reference == null ? List.of() : reference.keyPoints());
            }).toList();
            dto = new VoiceEvaluationDetailDTO(sessionId, report.totalQuestions(), report.overallScore(),
                    report.overallFeedback(), report.strengths(), report.improvements(), answers);
        }
        saveEvaluation(dto);
        return dto;
    }

    public VoiceEvaluationDetailDTO getEvaluation(Long sessionId) {
        VoiceInterviewEvaluationEntity entity = evaluationRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "评估结果不存在: " + sessionId));
        try {
            List<VoiceEvaluationDetailDTO.AnswerDetail> answers = objectMapper.readValue(
                    entity.getAnswersJson(), new TypeReference<List<VoiceEvaluationDetailDTO.AnswerDetail>>() {});
            return new VoiceEvaluationDetailDTO(
                    sessionId,
                    answers.size(),
                    entity.getOverallScore() == null ? 0 : entity.getOverallScore(),
                    entity.getOverallFeedback(),
                    objectMapper.readValue(entity.getStrengthsJson(), new TypeReference<List<String>>() {}),
                    objectMapper.readValue(entity.getImprovementsJson(), new TypeReference<List<String>>() {}),
                    answers
            );
        } catch (Exception e) {
            log.error("反序列化语音评估结果失败: sessionId={}", sessionId, e);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "评估结果读取失败");
        }
    }

    private void saveEvaluation(VoiceEvaluationDetailDTO dto) {
        try {
            VoiceInterviewEvaluationEntity entity = evaluationRepository.findBySessionId(dto.sessionId())
                    .orElseGet(VoiceInterviewEvaluationEntity::new);
            entity.setSessionId(dto.sessionId());
            entity.setOverallScore(dto.overallScore());
            entity.setOverallFeedback(dto.overallFeedback());
            entity.setStrengthsJson(objectMapper.writeValueAsString(dto.strengths()));
            entity.setImprovementsJson(objectMapper.writeValueAsString(dto.improvements()));
            entity.setAnswersJson(objectMapper.writeValueAsString(dto.answers()));
            evaluationRepository.save(entity);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "评估结果保存失败");
        }
    }

}
