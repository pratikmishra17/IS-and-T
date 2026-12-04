package com.isandt.backend.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.isandt.backend.dto.TaskDtos.TaskResponse;
import com.isandt.backend.entity.TimeOffRequest.TimeOffStatus;

/**
 * Request and response shapes for time off: what the endpoints read from JSON and send back.
 */
public final class TimeOffDtos {

	private TimeOffDtos() {
	}

	/** An admin's optional note when approving or declining. */
	public record ReviewBody(@Size(max = 500) String note) {
	}

	/** What a student asks for: a date, and start/end for part of a day (both empty for the whole day). */
	public record TimeOffBody(
			@NotNull LocalDate date,
			@JsonFormat(pattern = "HH:mm") LocalTime start,
			@JsonFormat(pattern = "HH:mm") LocalTime end,
			@Size(max = 500) String reason) {
	}

	/**
	 * A time-off request as the API sends it. affectedTasks: the student's assigned tasks inside the
	 * requested time, so the admin sees what approving would move to someone else.
	 */
	public record TimeOffResponse(Long id, Long studentId, String studentName, LocalDate date,
			@JsonFormat(pattern = "HH:mm") LocalTime start, @JsonFormat(pattern = "HH:mm") LocalTime end, String reason,
			TimeOffStatus status, Instant submittedAt, Instant reviewedAt, String reviewNote, List<TaskResponse> affectedTasks) {
	}

}
