package interview.modules.interviewschedule.service;

import interview.common.ai.StructuredOutputInvoker;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.modules.interviewschedule.model.CreateInterviewScheduleRequest;
import interview.modules.interviewschedule.model.ParseResponse;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InterviewParseServiceTest {
    private final ChatClient chatClient = mock(ChatClient.class);
    private final StructuredOutputInvoker invoker = mock(StructuredOutputInvoker.class);

    @Test
    void parsesLocalTimeAndMultiwordPositionWithoutCallingAi() throws Exception {
        ParseResponse response = parser().parse("""
                公司：Example Labs
                岗位：Java Backend Engineer
                面试时间：2026年12月9日 9:30
                面试官：张三
                第 2 轮
                https://example.com/meet。
                """, "other");

        assertThat(response.parseMethod()).isEqualTo("rule");
        assertThat(response.data().companyName()).isEqualTo("Example Labs");
        assertThat(response.data().position()).isEqualTo("Java Backend Engineer");
        assertThat(response.data().interviewTime()).isEqualTo(LocalDateTime.of(2026, 12, 9, 9, 30));
        assertThat(response.data().roundNumber()).isEqualTo(2);
        assertThat(response.data().interviewer()).isEqualTo("张三");
        assertThat(response.data().meetingLink()).isEqualTo("https://example.com/meet");
        verifyNoInteractions(invoker);
    }

    @Test
    void missingRuleFieldsUseStructuredAiOutput() throws Exception {
        String invitation = "请于12月10日下午三点参加 Example 的后端复试";
        var expected = new CreateInterviewScheduleRequest("Example", "后端", LocalDateTime.of(2026, 12, 10, 15, 0),
                "VIDEO", null, 2, null, null);
        when(invoker.invoke(eq(chatClient), any(), eq(invitation), any(), eq(ErrorCode.AI_SERVICE_ERROR),
                any(), any(), any())).thenReturn(expected);

        ParseResponse response = parser().parse(invitation, null, 42L);

        assertThat(response.success()).isTrue();
        assertThat(response.parseMethod()).isEqualTo("ai");
        assertThat(response.data()).isEqualTo(expected);
    }

    @Test
    void invalidCalendarDateAndUnavailableAiReturnRecoverableParseFailure() throws Exception {
        String invitation = "公司：Example\n职位：后端\n时间：2026-02-30 10:00";
        when(invoker.invoke(eq(chatClient), any(), eq(invitation), any(), eq(ErrorCode.AI_SERVICE_ERROR),
                any(), any(), any())).thenThrow(new BusinessException(ErrorCode.AI_SERVICE_ERROR));

        ParseResponse response = parser().parse(invitation, null);

        assertThat(response.success()).isFalse();
        assertThat(response.data()).isNull();
    }

    private InterviewParseService parser() throws Exception {
        UserLlmChatClientRegistry registry = mock(UserLlmChatClientRegistry.class);
        when(registry.getDefaultChatClient(null)).thenReturn(chatClient);
        when(registry.getDefaultChatClient(42L)).thenReturn(chatClient);
        return new InterviewParseService(registry, invoker, new ClassPathResource("prompts/schedule-invitation-system.st"));
    }
}
