package interview.modules.knowledgebase.repository;

import interview.modules.knowledgebase.model.RagChatMessageEntity;
import interview.modules.knowledgebase.model.RagChatMessageEntity.MessageType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * RAG聊天消息Repository
 */
@Repository
public interface RagChatMessageRepository extends JpaRepository<RagChatMessageEntity, Long> {

    /**
     * 获取会话的所有消息（按顺序）
     */
    List<RagChatMessageEntity> findBySessionIdOrderByMessageOrderAsc(Long sessionId);

    @Query("""
            SELECT m FROM RagChatMessageEntity m
            WHERE m.session.id = :sessionId AND m.messageOrder < :beforeOrder AND m.completed = TRUE
            ORDER BY m.messageOrder DESC, m.id DESC
            """)
    List<RagChatMessageEntity> findRecentCompletedBefore(
            @Param("sessionId") Long sessionId, @Param("beforeOrder") int beforeOrder, Pageable page);

    @Modifying
    @Query("""
            UPDATE RagChatMessageEntity m SET m.content = :content, m.completed = TRUE, m.updatedAt = :updatedAt
            WHERE m.id = :id AND m.completed = FALSE
              AND m.session.id IN (SELECT s.id FROM RagChatSessionEntity s WHERE s.userId = :userId)
            """)
    int finishPendingMessage(@Param("id") Long id, @Param("userId") Long userId,
                             @Param("content") String content, @Param("updatedAt") LocalDateTime updatedAt);

    /**
     * 获取会话的最后一条消息
     */
    Optional<RagChatMessageEntity> findTopBySessionIdOrderByMessageOrderDesc(Long sessionId);

    /**
     * 获取会话消息数量
     */
    @Query("SELECT COUNT(m) FROM RagChatMessageEntity m WHERE m.session.id = :sessionId")
    Integer countBySessionId(@Param("sessionId") Long sessionId);

    /**
     * 查找未完成的消息（流式响应中断时清理用）
     */
    List<RagChatMessageEntity> findBySessionIdAndCompletedFalse(Long sessionId);

    /**
     * 删除会话的所有消息
     */
    void deleteBySessionId(Long sessionId);

    /**
     * 统计所有用户消息数（即总提问次数）
     */
    long countByType(MessageType type);

    @Query("SELECT COUNT(m) FROM RagChatMessageEntity m WHERE m.session.userId = :userId AND m.type = :type")
    long countByUserIdAndType(@Param("userId") Long userId, @Param("type") MessageType type);
}
