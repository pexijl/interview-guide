package com.manbo.modules.interviewschedule.service;

import com.manbo.modules.interviewschedule.model.InterviewStatus;
import com.manbo.modules.interviewschedule.repository.InterviewScheduleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class ScheduleStatusUpdater {

    private final InterviewScheduleRepository repository;

    /**
     * 是否自动将超时未更新的待面试日程标记为已取消（默认关闭，避免正在面试或已面完忘点完成的日程被误标为取消）。
     */
    @Value("${app.interview.schedule.auto-cancel-expired:false}")
    private boolean autoCancelExpired;

    /**
     * 开启自动取消时的宽限小时数（默认 24 小时）。
     */
    @Value("${app.interview.schedule.expire-grace-hours:24}")
    private long expireGraceHours;

    @Scheduled(cron = "0 0 * * * ?")
    @Transactional
    public void updateExpiredInterviews() {
        if (!autoCancelExpired) {
            return;
        }
        LocalDateTime cutoff = LocalDateTime.now().minusHours(Math.max(1, expireGraceHours));
        int updated = repository.updateStatusByStatusAndInterviewTimeBefore(
                InterviewStatus.CANCELLED, InterviewStatus.PENDING, cutoff);

        if (updated > 0) {
            log.info("已将 {} 条超过 {} 小时未处理的过期面试标记为已取消", updated, expireGraceHours);
        }
    }
}
