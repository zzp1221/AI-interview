package interview.modules.interview.service;

import interview.common.ai.StructuredOutputInvoker;
import interview.common.exception.ErrorCode;
import interview.modules.interview.model.InterviewQuestionDTO;
import interview.modules.interview.model.InterviewQuestionDTO.QuestionType;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.core.io.ClassPathResource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnswerEvaluationServiceTest {

    @Test
    void keepsFollowUpWithParentAndMatchesScoresByIndex() throws Exception {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(mock(ChatClient.class));
        StructuredOutputInvoker invoker = mock(StructuredOutputInvoker.class);
        when(invoker.invoke(any(), anyString(), anyString(), any(), eq(ErrorCode.INTERVIEW_EVALUATION_FAILED),
            anyString(), eq("批次评估"), any())).thenAnswer(invocation -> {
            String prompt = invocation.getArgument(2);
            assertThat(prompt).contains("questionIndex=0", "questionIndex=1", "追问题，主问题 questionIndex=0",
                "题库参考答案: 题库标准答案", "题库参考要点: 要点一、要点二");
            BeanOutputConverter<?> converter = invocation.getArgument(3);
            return converter.convert("""
                {
                  "overallScore": 70,
                  "overallFeedback": "总结",
                  "strengths": [],
                  "improvements": [],
                  "questionEvaluations": [
                    {"questionIndex": 1, "score": 60, "feedback": "追问反馈", "referenceAnswer": "追问解析"},
                    {"questionIndex": 0, "score": 80, "feedback": "主问题反馈", "referenceAnswer": "主问题解析"}
                  ]
                }
                """);
        });
        AnswerEvaluationService service = new AnswerEvaluationService(builder, invoker,
            prompt("interview-evaluation-system"), prompt("interview-evaluation-user"),
            prompt("interview-evaluation-summary-system"), prompt("interview-evaluation-summary-user"), 1);

        var report = service.evaluateInterview("session", "简历", List.of(
            InterviewQuestionDTO.create(0, "主问题", QuestionType.PROJECT, "项目").withAnswer("答案一"),
            InterviewQuestionDTO.create(1, "追问", QuestionType.PROJECT, "项目", true, 0)
                .withReference("题库标准答案", List.of("要点一", "要点二")).withAnswer("答案二")));

        assertThat(report.questionDetails()).extracting(result -> result.score()).containsExactly(80, 60);
        assertThat(report.referenceAnswers()).extracting(result -> result.referenceAnswer())
            .containsExactly("主问题解析", "题库标准答案");
        assertThat(report.referenceAnswers().get(1).keyPoints()).containsExactly("要点一", "要点二");
    }

    private ClassPathResource prompt(String name) {
        return new ClassPathResource("prompts/" + name + ".st");
    }
}
