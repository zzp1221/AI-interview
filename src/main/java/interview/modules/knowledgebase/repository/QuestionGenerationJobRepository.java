package interview.modules.knowledgebase.repository;

import interview.modules.knowledgebase.model.QuestionGenerationJobEntity;
import interview.modules.knowledgebase.model.QuestionGenerationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface QuestionGenerationJobRepository extends JpaRepository<QuestionGenerationJobEntity, Long> {
    boolean existsByKnowledgeBase_IdAndStatusIn(Long knowledgeBaseId, List<QuestionGenerationStatus> statuses);

    Optional<QuestionGenerationJobEntity> findByIdAndUserId(Long id, Long userId);

    Optional<QuestionGenerationJobEntity> findFirstByKnowledgeBase_IdAndUserIdOrderByCreatedAtDesc(
            Long knowledgeBaseId, Long userId);

    Optional<QuestionGenerationJobEntity> findByIdAndStatusAndAttemptId(
            Long id, QuestionGenerationStatus status, String attemptId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT j FROM QuestionGenerationJobEntity j "
            + "WHERE j.id = :id AND j.status = :status AND j.attemptId = :attemptId")
    Optional<QuestionGenerationJobEntity> findAttemptForUpdate(@Param("id") Long id,
                                                              @Param("status") QuestionGenerationStatus status,
                                                              @Param("attemptId") String attemptId);

    List<QuestionGenerationJobEntity> findByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
            QuestionGenerationStatus status, LocalDateTime before, Pageable page);

    @Modifying
    @Query("UPDATE QuestionGenerationJobEntity j SET j.status = :next, j.attemptId = :attemptId, "
            + "j.errorMessage = NULL, j.updatedAt = :now "
            + "WHERE j.id = :id AND j.status = :current")
    int claim(@Param("id") Long id, @Param("current") QuestionGenerationStatus current,
              @Param("next") QuestionGenerationStatus next, @Param("attemptId") String attemptId,
              @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE QuestionGenerationJobEntity j SET j.status = :next, j.attemptId = NULL, "
            + "j.errorMessage = :error, j.updatedAt = :now "
            + "WHERE j.id = :id AND j.status = :current "
            + "AND ((:attemptId IS NULL AND j.attemptId IS NULL) OR j.attemptId = :attemptId)")
    int closeAttempt(@Param("id") Long id, @Param("current") QuestionGenerationStatus current,
                     @Param("next") QuestionGenerationStatus next, @Param("attemptId") String attemptId,
                     @Param("error") String error, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE QuestionGenerationJobEntity j SET j.status = :pending, j.attemptId = NULL, "
            + "j.recoveryCount = j.recoveryCount + 1, j.updatedAt = :now "
            + "WHERE j.id = :id AND j.status = :processing AND j.updatedAt < :cutoff")
    int recoverProcessing(@Param("id") Long id, @Param("processing") QuestionGenerationStatus processing,
                          @Param("pending") QuestionGenerationStatus pending,
                          @Param("cutoff") LocalDateTime cutoff, @Param("now") LocalDateTime now);

    @Modifying
    @Query("UPDATE QuestionGenerationJobEntity j SET j.recoveryCount = j.recoveryCount + 1, j.updatedAt = :now "
            + "WHERE j.id = :id AND j.status = :pending AND j.updatedAt < :cutoff")
    int touchPendingForRecovery(@Param("id") Long id, @Param("pending") QuestionGenerationStatus pending,
                                @Param("cutoff") LocalDateTime cutoff, @Param("now") LocalDateTime now);

    @Modifying
    @Query("DELETE FROM QuestionGenerationJobEntity j WHERE j.knowledgeBase.id = :knowledgeBaseId")
    int deleteAllByKnowledgeBaseId(@Param("knowledgeBaseId") Long knowledgeBaseId);
}
