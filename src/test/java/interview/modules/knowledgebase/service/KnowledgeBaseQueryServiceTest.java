package interview.modules.knowledgebase.service;

import interview.common.config.KnowledgeBaseQueryProperties;
import interview.modules.llmprovider.service.UserLlmChatClientRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.core.io.DefaultResourceLoader;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KnowledgeBaseQueryServiceTest {
    private static final List<Long> KNOWLEDGE_BASE_IDS = List.of(2L);
    private static final String QUESTION = "要如何判断当前配置是否正常生效";

    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final UserLlmChatClientRegistry chatClientRegistry = mock(UserLlmChatClientRegistry.class);
    private final KnowledgeBaseVectorService vectors = mock(KnowledgeBaseVectorService.class);
    private final KnowledgeBaseQueryService service;

    KnowledgeBaseQueryServiceTest() throws IOException {
        when(chatClientRegistry.getDefaultChatClient(1L)).thenReturn(client);
        KnowledgeBaseQueryProperties properties = new KnowledgeBaseQueryProperties();
        properties.getRewrite().setEnabled(false);
        service = new KnowledgeBaseQueryService(chatClientRegistry, vectors, mock(KnowledgeBaseListService.class),
                mock(KnowledgeBaseCountService.class), properties, new DefaultResourceLoader());
        when(vectors.similaritySearch(QUESTION, KNOWLEDGE_BASE_IDS, 8, 0.28))
                .thenReturn(List.of(new Document("可从启动日志验证。", Map.of("kb_id", "2", "source_name", "原始资料"))));
    }

    @Test
    void partialAnswerThatMentionsMissingInformationStillHasSources() {
        String answer = "如果信息不足，可以先检查启动日志 [S1]。";
        when(client.prompt().system(anyString()).user(anyString()).stream().content()).thenReturn(Flux.just(answer));

        StepVerifier.create(service.answerQuestionStream(1L, KNOWLEDGE_BASE_IDS, QUESTION))
                .expectNext(answer)
                .assertNext(footer -> assertThat(footer).contains("参考片段", "[S1] 原始资料"))
                .verifyComplete();
        verify(chatClientRegistry).getDefaultChatClient(1L);
    }

    @Test
    void explicitRefusalDoesNotAttachSources() {
        when(client.prompt().system(anyString()).user(anyString()).stream().content())
                .thenReturn(Flux.just("KNOWLEDGE_", "BASE_NO_RESULT").concatWith(Flux.never()));

        StepVerifier.create(service.answerQuestionStream(1L, KNOWLEDGE_BASE_IDS, QUESTION))
                .assertNext(answer -> assertThat(answer).contains("未检索到相关信息"))
                .verifyComplete();
        verify(chatClientRegistry).getDefaultChatClient(1L);
    }

    @Test
    void usesTheAuthenticatedUsersDefaultModelForRewriteAndAnswer() {
        KnowledgeBaseQueryProperties properties = new KnowledgeBaseQueryProperties();
        KnowledgeBaseQueryService rewriteService;
        try {
            rewriteService = new KnowledgeBaseQueryService(chatClientRegistry, vectors,
                    mock(KnowledgeBaseListService.class), mock(KnowledgeBaseCountService.class), properties,
                    new DefaultResourceLoader());
        } catch (IOException error) {
            throw new AssertionError(error);
        }
        when(client.prompt().user(anyString()).call().content()).thenReturn(QUESTION);
        when(client.prompt().system(anyString()).user(anyString()).stream().content())
                .thenReturn(Flux.just("资料回答。"));

        StepVerifier.create(rewriteService.answerQuestionStream(1L, KNOWLEDGE_BASE_IDS, QUESTION, "用户：前一轮问题"))
                .expectNext("资料回答。")
                .assertNext(footer -> assertThat(footer).contains("参考片段"))
                .verifyComplete();

        verify(chatClientRegistry, times(2)).getDefaultChatClient(1L);
    }

    @Test
    void usesTheAuthenticatedUsersDefaultModelForNonStreamingAnswers() {
        when(client.prompt().system(anyString()).user(anyString()).call().content())
                .thenReturn("可从启动日志验证 [S1]。");

        String answer = service.answerQuestion(1L, KNOWLEDGE_BASE_IDS, QUESTION);

        assertThat(answer).contains("可从启动日志验证", "参考片段", "[S1] 原始资料");
        verify(chatClientRegistry).getDefaultChatClient(1L);
    }
}
