package interview.modules.knowledgebase.service;

import interview.common.exception.BusinessException;
import interview.common.exception.ErrorCode;
import interview.infrastructure.mapper.KnowledgeBaseMapper;
import interview.infrastructure.mapper.RagChatMapper;
import interview.modules.knowledgebase.model.KnowledgeBaseEntity;
import interview.modules.knowledgebase.model.KnowledgeBaseListItemDTO;
import interview.modules.knowledgebase.model.RagChatDTO.CreateSessionRequest;
import interview.modules.knowledgebase.model.RagChatDTO.SessionDTO;
import interview.modules.knowledgebase.model.RagChatDTO.SessionDetailDTO;
import interview.modules.knowledgebase.model.RagChatDTO.SessionListItemDTO;
import interview.modules.knowledgebase.model.RagChatMessageEntity;
import interview.modules.knowledgebase.model.RagChatSessionEntity;
import interview.modules.knowledgebase.repository.KnowledgeBaseRepository;
import interview.modules.knowledgebase.repository.RagChatMessageRepository;
import interview.modules.knowledgebase.repository.RagChatSessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;

/**
 * RAG 聊天会话服务
 * 提供RAG聊天会话的创建、获取、更新、删除等操作
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagChatSessionService {

    private static final int HISTORY_MESSAGES = 10;
    private static final int HISTORY_MESSAGE_CHARS = 1500;

    private final RagChatSessionRepository sessionRepository;
    private final RagChatMessageRepository messageRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeBaseQueryService queryService;
    private final RagChatMapper ragChatMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;

    /**
     * 创建新会话
     */
    @Transactional
    public SessionDTO createSession(Long userId, CreateSessionRequest request) {
        // 验证知识库存在
        List<KnowledgeBaseEntity> knowledgeBases = knowledgeBaseRepository
            .findByIdInAndUserId(request.knowledgeBaseIds(), userId);

        if (knowledgeBases.size() != request.knowledgeBaseIds().stream().distinct().count()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分知识库不存在");
        }

        // 创建会话
        RagChatSessionEntity session = new RagChatSessionEntity();
        session.setUserId(userId);
        session.setTitle(request.title() != null && !request.title().isBlank()
            ? request.title()
            : generateTitle(knowledgeBases));
        session.setKnowledgeBases(new HashSet<>(knowledgeBases));

        session = sessionRepository.save(session);

        log.info("创建 RAG 聊天会话: id={}, title={}", session.getId(), session.getTitle());

        return ragChatMapper.toSessionDTO(session);
    }

    /**
     * 获取会话列表
     */
    public List<SessionListItemDTO> listSessions(Long userId) {
        return sessionRepository.findAllOrderByPinnedAndUpdatedAtDesc(userId)
            .stream()
            .map(ragChatMapper::toSessionListItemDTO)
            .toList();
    }

    /**
     * 获取会话详情（包含消息）
     * 分两次查询避免笛卡尔积问题
     */
    public SessionDetailDTO getSessionDetail(Long userId, Long sessionId) {
        // 先加载会话和知识库
        RagChatSessionEntity session = sessionRepository
            .findByIdAndUserIdWithKnowledgeBases(sessionId, userId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会话不存在"));

        // 再单独加载消息（避免笛卡尔积）
        List<RagChatMessageEntity> messages = messageRepository
            .findBySessionIdOrderByMessageOrderAsc(sessionId);

        // 转换知识库列表
        List<KnowledgeBaseListItemDTO> kbDTOs = knowledgeBaseMapper.toListItemDTOList(
            new java.util.ArrayList<>(session.getKnowledgeBases())
        );

        return ragChatMapper.toSessionDetailDTO(session, messages, kbDTOs);
    }

    /**
     * 准备流式消息（保存用户消息，创建 AI 消息占位）
     *
     * @return AI 消息的 ID
     */
    @Transactional
    public PreparedMessage prepareStreamMessage(Long userId, Long sessionId, String question) {
        RagChatSessionEntity session = lockSession(userId, sessionId);

        // 获取当前消息数量作为起始顺序
        int nextOrder = session.getMessageCount();

        // 保存用户消息
        RagChatMessageEntity userMessage = new RagChatMessageEntity();
        userMessage.setSession(session);
        userMessage.setType(RagChatMessageEntity.MessageType.USER);
        userMessage.setContent(question);
        userMessage.setMessageOrder(nextOrder);
        userMessage.setCompleted(true);
        messageRepository.save(userMessage);

        // 创建 AI 消息占位（未完成）
        RagChatMessageEntity assistantMessage = new RagChatMessageEntity();
        assistantMessage.setSession(session);
        assistantMessage.setType(RagChatMessageEntity.MessageType.ASSISTANT);
        assistantMessage.setContent("");
        assistantMessage.setMessageOrder(nextOrder + 1);
        assistantMessage.setCompleted(false);
        assistantMessage = messageRepository.save(assistantMessage);

        // 更新会话消息数量
        session.setMessageCount(nextOrder + 2);
        sessionRepository.save(session);

        log.info("准备流式消息: sessionId={}, messageId={}", sessionId, assistantMessage.getId());

        return new PreparedMessage(assistantMessage.getId(), sessionId, nextOrder, session.getKnowledgeBaseIds());
    }

    /**
     * 流式响应完成后更新消息
     */
    @Transactional
    public void completeStreamMessage(Long userId, Long messageId, String content) {
        if (messageRepository.finishPendingMessage(messageId, userId, content, LocalDateTime.now()) > 0) {
            log.info("完成流式消息: messageId={}, contentLength={}", messageId, content.length());
        }
    }

    /**
     * 获取流式回答
     */
    public Flux<String> getStreamAnswer(Long userId, PreparedMessage message, String question) {
        String history = messageRepository.findRecentCompletedBefore(
                message.sessionId(), message.questionOrder(), PageRequest.of(0, HISTORY_MESSAGES))
                .reversed().stream()
                .map(RagChatSessionService::formatHistoryMessage)
                .filter(line -> !line.isEmpty())
                .collect(Collectors.joining("\n"));
        return queryService.answerQuestionStream(userId, message.knowledgeBaseIds(), question, history);
    }

    /**
     * 更新会话标题
     */
    @Transactional
    public void updateSessionTitle(Long userId, Long sessionId, String title) {
        RagChatSessionEntity session = lockSession(userId, sessionId);

        session.setTitle(title);
        sessionRepository.save(session);

        log.info("更新会话标题: sessionId={}, title={}", sessionId, title);
    }

    /**
     * 切换会话置顶状态
     */
    @Transactional
    public void togglePin(Long userId, Long sessionId) {
        RagChatSessionEntity session = lockSession(userId, sessionId);

        // 处理 null 值（兼容旧数据）
        Boolean currentPinned = session.getIsPinned() != null ? session.getIsPinned() : false;
        session.setIsPinned(!currentPinned);
        sessionRepository.save(session);

        log.info("切换会话置顶状态: sessionId={}, isPinned={}", sessionId, session.getIsPinned());
    }

    /**
     * 更新会话的知识库关联
     */
    @Transactional
    public void updateSessionKnowledgeBases(Long userId, Long sessionId, List<Long> knowledgeBaseIds) {
        RagChatSessionEntity session = lockSession(userId, sessionId);

        List<KnowledgeBaseEntity> knowledgeBases = knowledgeBaseRepository
            .findByIdInAndUserId(knowledgeBaseIds, userId);

        if (knowledgeBases.size() != knowledgeBaseIds.stream().distinct().count()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "部分知识库不存在");
        }

        session.setKnowledgeBases(new HashSet<>(knowledgeBases));
        sessionRepository.save(session);

        log.info("更新会话知识库: sessionId={}, kbIds={}", sessionId, knowledgeBaseIds);
    }

    /**
     * 删除会话
     */
    @Transactional
    public void deleteSession(Long userId, Long sessionId) {
        sessionRepository.delete(lockSession(userId, sessionId));

        log.info("删除会话: sessionId={}", sessionId);
    }

    // ========== 私有方法 ==========

    private RagChatSessionEntity lockSession(Long userId, Long sessionId) {
        return sessionRepository.findOwnedSessionForUpdate(sessionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "会话不存在"));
    }

    private static String formatHistoryMessage(RagChatMessageEntity message) {
        String content = message.getContent();
        boolean assistant = message.getType() == RagChatMessageEntity.MessageType.ASSISTANT;
        if (assistant) {
            content = RagSources.withoutFooter(content);
            if (content.startsWith("【错误】") || content.startsWith("【已中断】")) {
                return "";
            }
        }
        return (assistant ? "助手：" : "用户：") + content.substring(0, Math.min(content.length(), HISTORY_MESSAGE_CHARS));
    }

    public record PreparedMessage(Long id, Long sessionId, int questionOrder, List<Long> knowledgeBaseIds) {
    }

    private String generateTitle(List<KnowledgeBaseEntity> knowledgeBases) {
        if (knowledgeBases.isEmpty()) {
            return "新对话";
        }
        if (knowledgeBases.size() == 1) {
            return knowledgeBases.getFirst().getName();
        }
        return knowledgeBases.size() + " 个知识库对话";
    }
}
