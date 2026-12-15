package interview.modules.interviewschedule.repository;

import interview.modules.interviewschedule.model.InterviewScheduleEntity;
import interview.modules.interviewschedule.model.InterviewStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface InterviewScheduleRepository extends JpaRepository<InterviewScheduleEntity, Long> {
    @Query("""
            select s from InterviewScheduleEntity s where s.userId = :userId
              and (:status is null or s.status = :status)
              and (cast(:start as LocalDateTime) is null or s.interviewTime >= :start)
              and (cast(:end as LocalDateTime) is null or s.interviewTime <= :end)
            order by s.interviewTime asc, s.id asc
            """)
    List<InterviewScheduleEntity> search(Long userId, InterviewStatus status, LocalDateTime start, LocalDateTime end);

    @Modifying
    @Query("""
            update InterviewScheduleEntity s set s.status = :cancelled, s.updatedAt = :now
            where s.status = :pending and s.interviewTime < :now
            """)
    int cancelExpired(InterviewStatus pending, InterviewStatus cancelled, LocalDateTime now);

    Optional<InterviewScheduleEntity> findByIdAndUserId(Long id, Long userId);
}

