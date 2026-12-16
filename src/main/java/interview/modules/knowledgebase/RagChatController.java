package interview.modules.knowledgebase;

import interview.common.exception.BusinessException;
import interview.common.result.Result;
import interview.common.security.CurrentUserProvider;
import interview.modules.knowledgebase.model.RagChatDTO.*;
import interview.modules.knowledgebase.model.KnowledgeBaseStreamEvent;
import interview.modules.knowledgebase.service.RagChatSessionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * RAG 聊天控制器
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class RagChatController {

    private final RagChatSessionService sessionService;
    private final CurrentUserProvider currentUserProvider;

    /**
     * 创建新会话
     */
    @PostMapping("/api/rag-chat/sessions")
    public Result<SessionDTO> createSession(@Valid @RequestBody CreateSessionRequest request) {
        Long userId = currentUserProvider.getRequiredUserId();
        return Result.success(sessionService.createSession(userId, request));
    }

    /**
     * 获取会话列表
     */
    @GetMapping("/api/rag-chat/sessions")
    public Result<List<SessionListItemDTO>> listSessions() {
        Long userId = currentUserProvider.getRequiredUserId();
        return Result.success(sessionService.listSessions(userId));
    }

    /**
     * 获取会话详情（包含消息历史）
     * GET /api/rag-chat/sessions/{sessionId}
     */
    @GetMapping("/api/rag-chat/sessions/{sessionId}")
    public Result<SessionDetailDTO> getSessionDetail(@PathVariable Long sessionId) {
        Long userId = currentUserProvider.getRequiredUserId();
        return Result.success(sessionService.getSessionDetail(userId, sessionId));
    }

    /**
     * 更新会话标题
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/title")
    public Result<Void> updateSessionTitle(
            @PathVariable Long sessionId,
            @Valid @RequestBody UpdateTitleRequest request) {
        Long userId = currentUserProvider.getRequiredUserId();
        sessionService.updateSessionTitle(userId, sessionId, request.title());
        return Result.success(null);
    }

    /**
     * 切换会话置顶状态
     * PUT /api/rag-chat/sessions/{sessionId}/pin
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/pin")
    public Result<Void> togglePin(@PathVariable Long sessionId) {
        Long userId = currentUserProvider.getRequiredUserId();
        sessionService.togglePin(userId, sessionId);
        return Result.success(null);
    }

    /**
     * 更新会话知识库
     */
    @PutMapping("/api/rag-chat/sessions/{sessionId}/knowledge-bases")
    public Result<Void> updateSessionKnowledgeBases(
            @PathVariable Long sessionId,
            @Valid @RequestBody UpdateKnowledgeBasesRequest request) {
        Long userId = currentUserProvider.getRequiredUserId();
        sessionService.updateSessionKnowledgeBases(userId, sessionId, request.knowledgeBaseIds());
        return Result.success(null);
    }

    /**
     * 删除会话
     * DELETE /api/rag-chat/sessions/{sessionId}
     */
    @DeleteMapping("/api/rag-chat/sessions/{sessionId}")
    public Result<Void> deleteSession(@PathVariable Long sessionId) {
        Long userId = currentUserProvider.getRequiredUserId();
        sessionService.deleteSession(userId, sessionId);
        return Result.success(null);
    }

    /**
     * 发送消息（流式SSE）
     * 流式响应设计：
     * 1. 先同步保存用户消息和创建 AI 消息占位
     * 2. 返回流式响应
     * 3. 流式完成后通过回调更新消息
     */
    @PostMapping(value = "/api/rag-chat/sessions/{sessionId}/messages/stream",
                 produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<KnowledgeBaseStreamEvent>> sendMessageStream(
            @PathVariable Long sessionId,
            @Valid @RequestBody SendMessageRequest request) {
        Long userId = currentUserProvider.getRequiredUserId();

        log.info("收到 RAG 聊天流式请求: sessionId={}, questionLength={}", sessionId, request.question().length());

        var prepared = sessionService.prepareStreamMessage(userId, sessionId, request.question());
        StringBuffer fullContent = new StringBuffer();

        return Flux.defer(() -> sessionService.getStreamAnswer(userId, prepared, request.question()))
                .doOnNext(fullContent::append)
                .map(KnowledgeBaseStreamEvent::chunk)
                .concatWith(Mono.fromSupplier(() -> {
                    sessionService.completeStreamMessage(userId, prepared.id(), fullContent.toString());
                    return KnowledgeBaseStreamEvent.done();
                }))
                .onErrorResume(error -> {
                    String message = error instanceof BusinessException ? error.getMessage() : "回答生成失败，请稍后重试";
                    persistInterruptedAnswer(userId, prepared.id(), fullContent, "【错误】" + message);
                    log.warn("RAG 聊天流式错误: sessionId={}, errorType={}", sessionId, error.getClass().getSimpleName());
                    return Mono.just(KnowledgeBaseStreamEvent.error(message));
                })
                .doOnCancel(() -> persistInterruptedAnswer(userId, prepared.id(), fullContent, "【已中断】回答生成已取消"));
    }

    private void persistInterruptedAnswer(Long userId, Long messageId, StringBuffer fullContent, String fallback) {
        String partialContent = fullContent.toString();
        try {
            sessionService.completeStreamMessage(userId, messageId, partialContent.isEmpty() ? fallback : partialContent);
        } catch (RuntimeException error) {
            log.warn("RAG 聊天流式收尾失败: messageId={}, errorType={}", messageId, error.getClass().getSimpleName());
        }
    }
}
