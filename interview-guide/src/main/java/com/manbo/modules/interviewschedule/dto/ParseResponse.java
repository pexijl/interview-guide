package com.manbo.modules.interviewschedule.dto;

import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class ParseResponse {
    private Boolean success;
    private CreateInterviewScheduleRequest data;
    private Double confidence;
    private String parseMethod; // rule, ai
    private String log;
}
