package interview.modules.resume.service;

import interview.common.ai.StructuredOutputInvoker;
import interview.common.config.ResumeAnalysisProperties;
import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.DefaultResourceLoader;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResumeGradingServiceTest {
    @Test
    void analysisFailureIsPropagatedForStreamRetry() throws Exception {
        ChatClient chatClient = mock(ChatClient.class);
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(chatClient);

        StructuredOutputInvoker invoker = mock(StructuredOutputInvoker.class);
        BusinessException failure = new BusinessException(ErrorCode.RESUME_ANALYSIS_FAILED, "模型暂不可用");
        when(invoker.invoke(eq(chatClient), any(), any(), any(), eq(ErrorCode.RESUME_ANALYSIS_FAILED),
                any(), any(), any())).thenThrow(failure);
        var service = new ResumeGradingService(builder, invoker, new ResumeAnalysisProperties(), new DefaultResourceLoader());

        assertThatThrownBy(() -> service.analyzeResume("在项目中负责 Java 后端开发"))
                .isSameAs(failure);
    }
}
