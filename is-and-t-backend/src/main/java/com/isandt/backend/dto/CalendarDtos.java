package com.isandt.backend.dto;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.isandt.backend.entity.Holiday.HolidaySource;
import com.isandt.backend.entity.Holiday;
import com.isandt.backend.entity.Semester.SemesterType;
import com.isandt.backend.entity.Semester;

/**
 * Request and response shapes for semesters and holidays: what the endpoints read from JSON and send back.
 */
public final class CalendarDtos {

	private CalendarDtos() {
	}

	/** What adding or importing did: days added, and days skipped because they were already holidays. */
	public record HolidayChanges(int added, int skipped) {
	}

	/** Editing a holiday: its days now (ids, a range shows as one holiday) become the name and dates given. */
	public record HolidayEdit(@NotEmpty @Size(max = 400) List<@NotNull Long> ids, @NotNull @Valid HolidayRequest holiday) {
	}

	/** Adding a holiday by hand: one day (no "to"), or every day from "from" to "to". */
	public record HolidayRequest(@NotBlank @Size(max = 200) String name, @NotNull LocalDate from, LocalDate to) {
	}

	public record HolidayResponse(Long id, LocalDate date, String name, HolidaySource source) {

		public static HolidayResponse from(Holiday holiday) {
			return new HolidayResponse(holiday.getId(), holiday.getDate(), holiday.getName(), holiday.getSource());
		}

	}

	/** A semester as an admin types it, when adding or editing. Dates arrive as "2026-08-24". */
	public record SemesterDetails(
			@NotBlank @Size(max = 100) String name,
			@NotNull SemesterType type,
			@NotNull LocalDate startDate,
			@NotNull LocalDate endDate,
			@Min(1) @Max(80) int weeklyHourLimit) {
	}

	/** A semester as the API sends it. "current" means today (campus time) falls inside it. */
	public record SemesterResponse(Long id, String name, SemesterType type, LocalDate startDate, LocalDate endDate,
			int weeklyHourLimit, boolean current) {

		public static SemesterResponse from(Semester semester, LocalDate today) {
			return new SemesterResponse(semester.getId(), semester.getName(), semester.getType(), semester.getStartDate(),
					semester.getEndDate(), semester.getWeeklyHourLimit(), semester.contains(today));
		}

	}

}
