package interview.modules.voiceinterview.service;

import interview.modules.interview.model.InterviewQuestionDTO;
import interview.modules.interview.model.InterviewReportDTO;
import interview.modules.interview.service.AnswerEvaluationService;
import interview.modules.voiceinterview.model.VoiceInterviewMessageEntity;
import interview.modules.voiceinterview.repository.VoiceInterviewEvaluationRepository;
import interview.modules.voiceinterview.repository.VoiceInterviewMessageRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VoiceInterviewEvaluationServiceTest {
    @Test
    void evaluatesEachAnswerAgainstTheQuestionThatWasAskedBeforeIt() {
        var evaluations = mock(VoiceInterviewEvaluationRepository.class);
        var messages = mock(VoiceInterviewMessageRepository.class);
        var grading = mock(AnswerEvaluationService.class);
        var service = new VoiceInterviewEvaluationService(evaluations, messages, JsonMapper.builder().build(), grading);
        when(messages.findBySessionIdOrderBySequenceNumAsc(8L)).thenReturn(List.of(
                message(null, "第一题"),
                message("第一份回答", "第二题"),
                message("第二份回答", "第三题")));
        when(grading.evaluateInterview(eq("voice-8"), eq(""), anyList())).thenAnswer(call -> {
            List<InterviewQuestionDTO> questions = call.getArgument(2);
            var details = questions.stream().map(question -> new InterviewReportDTO.QuestionEvaluation(
                    question.questionIndex(), question.question(), question.category(), question.userAnswer(), 80, "反馈")).toList();
            var reference = new InterviewReportDTO.ReferenceAnswer(1, "第二题", "参考答案", List.of("要点"));
            return new InterviewReportDTO("voice-8", details.size(), 80, List.of(), details,
                    "总结", List.of(), List.of(), List.of(reference));
        });

        var result = service.generateEvaluation(8L);

        assertThat(result.answers()).extracting(answer -> answer.question()).containsExactly("第一题", "第二题");
        assertThat(result.answers()).extracting(answer -> answer.userAnswer()).containsExactly("第一份回答", "第二份回答");
        assertThat(result.answers().get(1).referenceAnswer()).isEqualTo("参考答案");
        var saved = ArgumentCaptor.forClass(interview.modules.voiceinterview.model.VoiceInterviewEvaluationEntity.class);
        verify(evaluations).save(saved.capture());
        assertThat(saved.getValue().getSessionId()).isEqualTo(8L);
    }

    private VoiceInterviewMessageEntity message(String userText, String aiText) {
        var message = new VoiceInterviewMessageEntity();
        message.setUserRecognizedText(userText);
        message.setAiGeneratedText(aiText);
        message.setPhase("TECH");
        return message;
    }
}
