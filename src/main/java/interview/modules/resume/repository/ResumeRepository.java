package interview.modules.resume.repository;


import interview.common.model.AsyncTaskStatus;
import interview.modules.resume.model.ResumeEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 简历Repository
 */
@Repository
public interface ResumeRepository extends JpaRepository<ResumeEntity, Long> {
    
    /**
     * 根据文件哈希查找简历（用于去重）
     */
    Optional<ResumeEntity> findByFileHash(String fileHash);

    /**
     * 增加用户隔离查询方法
     * @param userId
     * @param fileHash
     * @return
     */
    Optional<ResumeEntity> findByUserIdAndFileHash(Long userId, String fileHash);

    Optional<ResumeEntity> findByIdAndUserId(Long id, Long userId);

    List<ResumeEntity> findByUserIdOrderByUploadedAtDesc(Long userId);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.accessCount = coalesce(r.accessCount, 0) + 1, r.lastAccessedAt = :accessedAt
            where r.id = :id
            """)
    void recordAccess(Long id, LocalDateTime accessedAt);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.analyzeStatus = :processing, r.analyzeError = null,
                r.analyzeAttemptId = :attemptId, r.analyzeUpdatedAt = :now
            where r.id = :id and (r.analyzeStatus = :pending or r.analyzeStatus is null)
            """)
    int claimAnalysis(Long id, AsyncTaskStatus pending, AsyncTaskStatus processing, String attemptId, LocalDateTime now);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.analyzeStatus = :next, r.analyzeError = :error,
                r.analyzeAttemptId = null, r.analyzeUpdatedAt = :now
            where r.id = :id and r.analyzeStatus = :processing and r.analyzeAttemptId = :attemptId
            """)
    int finishAnalysisAttempt(Long id, AsyncTaskStatus processing, String attemptId,
                              AsyncTaskStatus next, String error, LocalDateTime now);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.resumeText = :content
            where r.id = :id and r.analyzeAttemptId = :attemptId
            """)
    void cacheAnalysisText(Long id, String attemptId, String content);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.analyzeStatus = :failed, r.analyzeError = :error, r.analyzeUpdatedAt = :now
            where r.id = :id and r.analyzeStatus = :pending
            """)
    int failQueuedAnalysis(Long id, AsyncTaskStatus pending, AsyncTaskStatus failed, String error, LocalDateTime now);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.analyzeStatus = :pending, r.analyzeError = null,
                r.analyzeAttemptId = null, r.analyzeUpdatedAt = :now, r.analyzeRecoveryCount = 0
            where r.id = :id and r.userId = :userId
              and (r.analyzeStatus is null or r.analyzeStatus not in (:pending, :processing))
            """)
    int prepareReanalysis(Long id, Long userId, AsyncTaskStatus pending, AsyncTaskStatus processing, LocalDateTime now);

    @Query("""
            select r.id from ResumeEntity r
            where r.analyzeStatus = :status and coalesce(r.analyzeUpdatedAt, r.uploadedAt) < :cutoff
            order by coalesce(r.analyzeUpdatedAt, r.uploadedAt) asc, r.id asc
            """)
    List<Long> findStaleAnalyses(AsyncTaskStatus status, LocalDateTime cutoff, Pageable page);

    @Transactional
    @Modifying
    @Query("""
            update ResumeEntity r set r.analyzeStatus = :pending, r.analyzeError = null,
                r.analyzeAttemptId = null, r.analyzeUpdatedAt = :now,
                r.analyzeRecoveryCount = coalesce(r.analyzeRecoveryCount, 0) + 1
            where r.id = :id and r.analyzeStatus = :expected
              and coalesce(r.analyzeUpdatedAt, r.uploadedAt) < :cutoff
            """)
    int recoverStaleAnalysis(Long id, AsyncTaskStatus expected, AsyncTaskStatus pending,
                             LocalDateTime cutoff, LocalDateTime now);

    @Query("select r.analyzeRecoveryCount from ResumeEntity r where r.id = :id")
    Optional<Integer> findAnalyzeRecoveryCount(Long id);
    
    /**
     * 检查文件哈希是否存在
     */
    boolean existsByFileHash(String fileHash);
}
