package interview.modules.knowledgebase.repository;

import interview.modules.knowledgebase.model.KnowledgeBaseQuestionEntity;
import interview.modules.knowledgebase.model.KnowledgeBaseQuestionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface KnowledgeBaseQuestionRepository extends JpaRepository<KnowledgeBaseQuestionEntity, Long> {
    @Query("""
            SELECT q FROM KnowledgeBaseQuestionEntity q
            WHERE q.knowledgeBase.id = :knowledgeBaseId AND q.knowledgeBase.userId = :userId
              AND (:status IS NULL OR q.status = :status)
              AND (:category IS NULL OR q.category = :category)
              AND (:keyword IS NULL OR LOWER(q.question) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(q.referenceAnswer) LIKE LOWER(CONCAT('%', :keyword, '%')))
            ORDER BY q.updatedAt DESC, q.id DESC
            """)
    List<KnowledgeBaseQuestionEntity> findOwnedQuestions(
            @Param("knowledgeBaseId") Long knowledgeBaseId,
            @Param("userId") Long userId,
            @Param("status") KnowledgeBaseQuestionStatus status,
            @Param("category") String category,
            @Param("keyword") String keyword);

    Optional<KnowledgeBaseQuestionEntity> findByIdAndKnowledgeBase_UserId(Long id, Long userId);

    @Query("""
            SELECT DISTINCT q.category FROM KnowledgeBaseQuestionEntity q
            WHERE q.knowledgeBase.id = :knowledgeBaseId AND q.knowledgeBase.userId = :userId
              AND q.status = :status
            ORDER BY q.category
            """)
    List<String> findOwnedCategories(@Param("knowledgeBaseId") Long knowledgeBaseId,
                                     @Param("userId") Long userId,
                                     @Param("status") KnowledgeBaseQuestionStatus status);

    List<KnowledgeBaseQuestionEntity> findByIdInAndKnowledgeBase_IdAndKnowledgeBase_UserIdAndStatus(
            List<Long> ids, Long knowledgeBaseId, Long userId, KnowledgeBaseQuestionStatus status);

    @Modifying
    @Query("DELETE FROM KnowledgeBaseQuestionEntity q WHERE q.knowledgeBase.id = :knowledgeBaseId")
    int deleteAllByKnowledgeBaseId(@Param("knowledgeBaseId") Long knowledgeBaseId);
}
