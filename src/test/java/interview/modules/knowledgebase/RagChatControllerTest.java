package interview.modules.knowledgebase;

import interview.common.security.CurrentUserProvider;
import interview.modules.knowledgebase.model.RagChatDTO.SendMessageRequest;
import interview.modules.knowledgebase.service.RagChatSessionService;
import interview.modules.knowledgebase.service.RagChatSessionService.PreparedMessage;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagChatControllerTest {
    private static final SendMessageRequest QUESTION = new SendMessageRequest("再说说它的限制");
    private static final PreparedMessage PREPARED = new PreparedMessage(3L, 2L, 4, List.of(5L));

    private final RagChatSessionService sessions = mock(RagChatSessionService.class);
    private final CurrentUserProvider users = mock(CurrentUserProvider.class);
    private final RagChatController controller = new RagChatController(sessions, users);

    RagChatControllerTest() {
        when(users.getRequiredUserId()).thenReturn(1L);
        when(sessions.prepareStreamMessage(1L, 2L, QUESTION.question())).thenReturn(PREPARED);
    }

    @Test
    void sendsCompletionAfterSavingUnmodifiedContent() {
        String content = "示例：\n`\\n`";
        when(sessions.getStreamAnswer(1L, PREPARED, QUESTION.question())).thenReturn(Flux.just(content));

        StepVerifier.create(controller.sendMessageStream(2L, QUESTION))
                .assertNext(event -> {
                    assertThat(event.event()).isEqualTo("chunk");
                    assertThat(event.data().text()).isEqualTo(content);
                })
                .assertNext(event -> {
                    assertThat(event.event()).isEqualTo("done");
                    verify(sessions).completeStreamMessage(1L, 3L, content);
                })
                .verifyComplete();
    }

    @Test
    void savesPartialContentWhenTheSubscriberCancels() {
        when(sessions.getStreamAnswer(1L, PREPARED, QUESTION.question()))
                .thenReturn(Flux.just("已生成部分").concatWith(Flux.never()));

        StepVerifier.create(controller.sendMessageStream(2L, QUESTION))
                .expectNextCount(1)
                .thenCancel()
                .verify();

        verify(sessions).completeStreamMessage(1L, 3L, "已生成部分");
    }
}
