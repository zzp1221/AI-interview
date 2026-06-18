package interview.modules.interviewschedule.model;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDateTime;

public record UpdateInterviewTimeRequest(@NotNull(message = "面试时间不能为空") LocalDateTime interviewTime) {
}
