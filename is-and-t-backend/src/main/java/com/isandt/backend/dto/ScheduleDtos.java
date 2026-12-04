package com.isandt.backend.dto;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.isandt.backend.dto.CalendarDtos.SemesterResponse;
import com.isandt.backend.entity.ScheduleRequest.ScheduleRequestStatus;
import com.isandt.backend.entity.ScheduleRequest;
import com.isandt.backend.entity.ShiftChangeRequest;
import com.isandt.backend.entity.ShiftException.ShiftExceptionType;
import com.isandt.backend.entity.ShiftException;

/**
 * Request and response shapes for schedules and shifts: what the endpoints read from JSON and send back.
 */
public final class ScheduleDtos {

	private ScheduleDtos() {
	}

	/** The latest request for a semester, or null if the student never submitted. */
	public record RequestInfo(Long id, ScheduleRequestStatus status, Instant submittedAt, Instant reviewedAt) {

		public static RequestInfo from(ScheduleRequest request) {
			return request == null ? null
					: new RequestInfo(request.getId(), request.getStatus(), request.getSubmittedAt(), request.getReviewedAt());
		}

	}

	/** One student's schedule for one semester, as the student or an admin sees it. */
	public record StudentSchedule(Long studentId, String studentName, SemesterResponse semester,
			List<TimeBlock> classes, List<TimeBlock> preferred, List<TimeBlock> shifts, double weeklyHours,
			RequestInfo request, List<ExceptionInfo> exceptions) {
	}

	/** A request waiting in the admin portal. */
	public record PendingRequest(Long id, Long studentId, String studentName, Long semesterId, String semesterName,
			Instant submittedAt) {
	}

	public record ExceptionInfo(Long id, LocalDate date, ShiftExceptionType type,
			@JsonFormat(pattern = "HH:mm") LocalTime start, @JsonFormat(pattern = "HH:mm") LocalTime end,
			String reason) {

		public static ExceptionInfo from(ShiftException exception) {
			return new ExceptionInfo(exception.getId(), exception.getDate(), exception.getType(), exception.getStart(),
					exception.getEnd(), exception.getReason());
		}

	}

	/**
	 * What deleting a semester also deletes: students with weekly shifts (and how many shifts), students
	 * who entered class times or hours, hours requests and shift changes.
	 */
	public record SemesterUsage(long studentsWithShifts, long weeklyShifts, long studentsWithAvailability, long hoursRequests,
			long shiftChanges) {
	}

	/** The team week view: Monday to Friday, every active student. */
	public record Week(LocalDate start, List<WeekDay> days, List<StudentWeek> students, Integer weeklyHourLimit,
			String semesterName) {
	}

	public record WeekDay(LocalDate date, String holiday) {
	}

	public record StudentWeek(Long studentId, String name, List<StudentDay> days, double hours, boolean overLimit) {
	}

	/** timeOff: approved time off for part of the day (already cut out of shifts). */
	public record StudentDay(LocalDate date, List<WeekShift> shifts, boolean cancelled, List<WeekShift> timeOff) {
	}

	public record WeekShift(@JsonFormat(pattern = "HH:mm") LocalTime start, @JsonFormat(pattern = "HH:mm") LocalTime end,
			boolean extra) {
	}

	public record Hours(@NotNull @JsonFormat(pattern = "HH:mm") LocalTime start,
			@NotNull @JsonFormat(pattern = "HH:mm") LocalTime end) {
	}

	/** A student's request: on this date (ONE_DAY) or this weekday from now on (EVERY_WEEK), work these hours (none = off). */
	public record ChangeRequest(@NotNull ShiftChangeRequest.Scope scope, @NotNull LocalDate date,
			@NotNull @Size(max = 6) List<@Valid Hours> hours, @Size(max = 500) String note) {
	}

	/** An admin's answer, with an optional note for the student. */
	public record Review(@Size(max = 500) String note) {
	}

	/**
	 * A request, with the hours that day has now so the change is easy to see. While it's waiting,
	 * weekHoursAfter is what the student's week would add up to if approved, next to the semester's limit.
	 */
	public record ChangeResponse(Long id, Long studentId, String studentName, ShiftChangeRequest.Scope scope, LocalDate date,
			DayOfWeek day, List<Hours> hours, List<Hours> currentHours, String note, ShiftChangeRequest.Status status,
			Instant submittedAt, Instant reviewedAt, String reviewNote, Double weekHoursAfter, Integer weeklyHourLimit) {
	}

	/** A student saving their class times and preferred hours for a semester. Replaces what was there. */
	public record AvailabilityRequest(
			@NotNull @Size(max = 50) List<@Valid TimeBlock> classes,
			@NotNull @Size(max = 30) List<@Valid TimeBlock> preferred) {
	}

	/** A one-off change: a day off (CANCEL, no times), an extra shift (EXTRA) or part of a day off (OFF), both with times. */
	public record ExceptionRequest(
			@NotNull LocalDate date,
			@NotNull ShiftExceptionType type,
			@JsonFormat(pattern = "HH:mm") LocalTime start,
			@JsonFormat(pattern = "HH:mm") LocalTime end,
			@Size(max = 255) String reason) {
	}

	/**
	 * An admin setting a student's weekly shifts for a semester. With requestId, this also approves
	 * that request (and emails the student).
	 */
	public record ShiftsRequest(@NotNull @Size(max = 30) List<@Valid TimeBlock> shifts, Long requestId) {
	}

	/**
	 * A weekly time block: "MONDAY 09:00–13:00". Used for class times, preferred hours and shifts.
	 * Times travel as "09:00" (@JsonFormat), the same format an HTML time input uses.
	 */
	public record TimeBlock(
			@NotNull DayOfWeek day,
			@NotNull @JsonFormat(pattern = "HH:mm") LocalTime start,
			@NotNull @JsonFormat(pattern = "HH:mm") LocalTime end) {

		public long minutes() {
			return Duration.between(start, end).toMinutes();
		}

		/** Same day, and the time ranges share at least one minute (back-to-back blocks don't overlap). */
		public boolean overlaps(TimeBlock other) {
			return day == other.day && start.isBefore(other.end) && other.start.isBefore(end);
		}

		public boolean isWeekend() {
			return day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY;
		}

		/** "Monday 09:00–13:00", for messages. */
		public String describe() {
			return day.getDisplayName(TextStyle.FULL, Locale.US) + " " + start + "–" + end;
		}

	}

}
