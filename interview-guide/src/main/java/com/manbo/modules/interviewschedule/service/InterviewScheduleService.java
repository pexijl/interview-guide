package com.manbo.modules.interviewschedule.service;

import com.manbo.common.exception.BusinessException;
import com.manbo.common.exception.ErrorCode;
import com.manbo.modules.auth.security.ResourceOwnershipGuard;
import com.manbo.modules.interviewschedule.dto.CreateInterviewScheduleRequest;
import com.manbo.modules.interviewschedule.dto.InterviewScheduleDTO;
import com.manbo.modules.interviewschedule.model.InterviewSchedule;
import com.manbo.modules.interviewschedule.model.InterviewStatus;
import com.manbo.modules.interviewschedule.repository.InterviewScheduleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class InterviewScheduleService {

    private final InterviewScheduleRepository repository;
    private final ResourceOwnershipGuard ownershipGuard;

    @Transactional
    public InterviewScheduleDTO create(CreateInterviewScheduleRequest request) {
        InterviewSchedule entity = new InterviewSchedule();
        BeanUtils.copyProperties(request, entity);
        entity.setUserId(ownershipGuard.currentUserId());
        entity.setStatus(InterviewStatus.PENDING);

        return toDTO(repository.save(entity));
    }

    @Transactional
    public InterviewScheduleDTO update(Long id, CreateInterviewScheduleRequest request) {
        InterviewSchedule entity = getOwnedByIdOrThrow(id);
        BeanUtils.copyProperties(request, entity, "id", "userId", "status");
        return toDTO(repository.save(entity));
    }

    @Transactional
    public void delete(Long id) {
        InterviewSchedule entity = getOwnedByIdOrThrow(id);
        repository.delete(entity);
    }

    @Transactional
    public InterviewScheduleDTO updateStatus(Long id, InterviewStatus status) {
        InterviewSchedule entity = getOwnedByIdOrThrow(id);
        entity.setStatus(status);
        return toDTO(repository.save(entity));
    }

    public List<InterviewScheduleDTO> getAll(InterviewStatus status, LocalDateTime start, LocalDateTime end) {
        if ((start == null) != (end == null)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "start 与 end 必须同时提供");
        }
        if (start != null && start.isAfter(end)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "start 不能晚于 end");
        }

        Long userId = ownershipGuard.currentUserId();
        List<InterviewSchedule> entities;

        if (status != null && start != null) {
            entities = repository.findByUserIdAndStatusAndInterviewTimeBetweenOrderByInterviewTimeAsc(
                    userId, status, start, end);
        } else if (start != null) {
            entities = repository.findByUserIdAndInterviewTimeBetweenOrderByInterviewTimeAsc(userId, start, end);
        } else if (status != null) {
            entities = repository.findByUserIdAndStatusOrderByInterviewTimeAsc(userId, status);
        } else {
            entities = repository.findByUserIdOrderByInterviewTimeAsc(userId);
        }

        return entities.stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    public InterviewScheduleDTO getById(Long id) {
        return toDTO(getOwnedByIdOrThrow(id));
    }

    private InterviewSchedule getOwnedByIdOrThrow(Long id) {
        InterviewSchedule entity = repository.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.INTERVIEW_SCHEDULE_NOT_FOUND, "面试日程不存在: " + id));
        ownershipGuard.assertOwnerOrAdmin(entity.getUserId(), "面试日程");
        return entity;
    }

    private InterviewScheduleDTO toDTO(InterviewSchedule entity) {
        InterviewScheduleDTO dto = new InterviewScheduleDTO();
        BeanUtils.copyProperties(entity, dto);
        return dto;
    }
}
