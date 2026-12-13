package com.manbo.modules.interviewschedule.repository;

import com.manbo.modules.interviewschedule.model.InterviewSchedule;
import com.manbo.modules.interviewschedule.model.InterviewStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface InterviewScheduleRepository extends JpaRepository<InterviewSchedule, Long> {
    List<InterviewSchedule> findByStatusAndInterviewTimeBefore(InterviewStatus status, LocalDateTime time);

    List<InterviewSchedule> findByStatus(InterviewStatus status);

    List<InterviewSchedule> findByInterviewTimeBetween(LocalDateTime start, LocalDateTime end);

    @Modifying
    @Query("UPDATE InterviewSchedule e SET e.status = :newStatus WHERE e.status = :oldStatus AND e.interviewTime < :cutoff")
    int updateStatusByStatusAndInterviewTimeBefore(
            @Param("newStatus") InterviewStatus newStatus,
            @Param("oldStatus") InterviewStatus oldStatus,
            @Param("cutoff") LocalDateTime cutoff);

    List<InterviewSchedule> findByUserIdOrderByInterviewTimeAsc(Long userId);

    List<InterviewSchedule> findByUserIdAndStatusOrderByInterviewTimeAsc(Long userId, InterviewStatus status);

    List<InterviewSchedule> findByUserIdAndInterviewTimeBetweenOrderByInterviewTimeAsc(
            Long userId, LocalDateTime start, LocalDateTime end);

    List<InterviewSchedule> findByUserIdAndStatusAndInterviewTimeBetweenOrderByInterviewTimeAsc(
            Long userId, InterviewStatus status, LocalDateTime start, LocalDateTime end);
}
