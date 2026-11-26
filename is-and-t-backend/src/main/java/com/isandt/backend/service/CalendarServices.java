package com.isandt.backend.service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.dto.CalendarDtos.HolidayChanges;
import com.isandt.backend.dto.CalendarDtos.HolidayEdit;
import com.isandt.backend.dto.CalendarDtos.HolidayRequest;
import com.isandt.backend.dto.CalendarDtos.HolidayResponse;
import com.isandt.backend.dto.CalendarDtos.SemesterDetails;
import com.isandt.backend.dto.CalendarDtos.SemesterResponse;
import com.isandt.backend.entity.Holiday.HolidaySource;
import com.isandt.backend.entity.Holiday;
import com.isandt.backend.entity.Semester;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.exception.ApiExceptionHandler.NotFoundException;
import com.isandt.backend.repo.Repositories.HolidayRepository;
import com.isandt.backend.repo.Repositories.SemesterRepository;
import com.isandt.backend.service.Events.HolidaysAdded;
import com.isandt.backend.util.Utils.Dates;
import com.isandt.backend.util.Utils.IcsHolidayParser;

/**
 * The semester calendar: semesters (SemesterService) and holidays (HolidayService).
 */
public final class CalendarServices {

	private CalendarServices() {
	}

	/**
	 * Semesters, managed in the admin portal. Rules: the end isn't before the start, names are
	 * unique, and semesters never overlap, so every date belongs to at most one semester.
	 */
	@Service
	public static class SemesterService {

		private final SemesterRepository semesters;

		private final Clock clock;

		public SemesterService(SemesterRepository semesters, Clock clock) {
			this.semesters = semesters;
			this.clock = clock;
		}

		@Transactional(readOnly = true)
		public List<SemesterResponse> list() {
			LocalDate today = LocalDate.now(clock);
			return semesters.findAllByOrderByStartDateDesc().stream().map(s -> SemesterResponse.from(s, today)).toList();
		}

		@Transactional
		public SemesterResponse create(SemesterDetails details) {
			if (semesters.existsByNameIgnoreCase(details.name().trim())) {
				throw new ConflictException("A semester called \"" + details.name().trim() + "\" already exists.");
			}
			check(details, null);
			return SemesterResponse.from(semesters.save(new Semester(details)), LocalDate.now(clock));
		}

		@Transactional
		public SemesterResponse update(Long id, SemesterDetails details) {
			Semester semester = find(id);
			if (!semester.getName().equalsIgnoreCase(details.name().trim())
					&& semesters.existsByNameIgnoreCase(details.name().trim())) {
				throw new ConflictException("A semester called \"" + details.name().trim() + "\" already exists.");
			}
			check(details, semester);
			semester.update(details);
			return SemesterResponse.from(semester, LocalDate.now(clock));
		}

		/** The semester a date falls in, if any (semesters never overlap, so there's at most one). */
		@Transactional(readOnly = true)
		public Optional<Semester> containing(LocalDate date) {
			return semesters.findAll().stream().filter(semester -> semester.contains(date)).findFirst();
		}

		/** Semesters that share at least one day with from..to (a week, for example). */
		@Transactional(readOnly = true)
		public List<Semester> overlapping(LocalDate from, LocalDate to) {
			return semesters.findAll().stream().filter(semester -> semester.overlaps(from, to)).toList();
		}

		/** The current semester and the ones after it: what students can plan their hours for. */
		@Transactional(readOnly = true)
		public List<SemesterResponse> currentAndUpcoming() {
			LocalDate today = LocalDate.now(clock);
			return semesters.findAllByOrderByStartDateDesc().reversed().stream()
					.filter(semester -> !semester.getEndDate().isBefore(today))
					.map(semester -> SemesterResponse.from(semester, today))
					.toList();
		}

		/** A semester as the API sends it, with "current" worked out for today. */
		public SemesterResponse describe(Semester semester) {
			return SemesterResponse.from(semester, LocalDate.now(clock));
		}

		@Transactional(readOnly = true)
		public Semester find(Long id) {
			return semesters.findById(id).orElseThrow(() -> new NotFoundException("Semester " + id + " not found."));
		}

		@Transactional
		public void delete(Long id) {
			Semester semester = find(id);
			ActivityLog.about(semester.getName());
			semesters.delete(semester);
		}

		/** The checks shared by create and update; "editing" is skipped when looking for overlaps. */
		private void check(SemesterDetails details, Semester editing) {
			if (details.endDate().isBefore(details.startDate())) {
				throw new ConflictException("The end date can't be before the start date.");
			}
			semesters.findAll().stream()
					.filter(other -> other != editing)
					.filter(other -> other.overlaps(details.startDate(), details.endDate()))
					.findFirst()
					.ifPresent(other -> {
						throw new ConflictException("These dates overlap " + other.getName() + " ("
								+ Dates.dayWithYear(other.getStartDate()) + " to " + Dates.dayWithYear(other.getEndDate()) + ").");
					});
		}

	}

	/**
	 * Holidays, managed in the admin portal: added by hand (one day or a range) or imported from an
	 * .ics file. Days that are already holidays are skipped, never duplicated.
	 */
	@Service
	public static class HolidayService {

		private final HolidayRepository holidays;

		private final ApplicationEventPublisher events;

		public HolidayService(HolidayRepository holidays, ApplicationEventPublisher events) {
			this.holidays = holidays;
			this.events = events;
		}

		@Transactional(readOnly = true)
		public List<HolidayResponse> list() {
			return holidays.findAllByOrderByDateAsc().stream().map(HolidayResponse::from).toList();
		}

		@Transactional
		public HolidayChanges add(HolidayRequest request) {
			LocalDate to = request.to() == null ? request.from() : request.to();
			ActivityLog.about(request.name() + ", " + Dates.range(request.from(), to));
			if (to.isBefore(request.from())) {
				throw new ConflictException("The last day can't be before the first day.");
			}
			if (request.from().plusDays(IcsHolidayParser.MAX_EVENT_DAYS).isBefore(to)) {
				throw new ConflictException("A holiday can be at most " + IcsHolidayParser.MAX_EVENT_DAYS + " days long.");
			}
			return save(request.from().datesUntil(to.plusDays(1))
					.map(day -> new IcsHolidayParser.ParsedHoliday(day, request.name()))
					.toList(), HolidaySource.MANUAL);
		}

		/** Replaces a holiday's days with the edited name and dates: both happen, or neither. */
		@Transactional
		public HolidayChanges edit(HolidayEdit edit) {
			List<Holiday> old = holidays.findAllById(edit.ids());
			if (old.size() != edit.ids().size()) {
				throw new NotFoundException("That holiday was changed or deleted meanwhile. Reload the page.");
			}
			holidays.deleteAll(old);
			holidays.flush();
			return add(edit.holiday());
		}

		@Transactional
		public HolidayChanges importIcs(String icsContent) {
			List<IcsHolidayParser.ParsedHoliday> parsed = IcsHolidayParser.parse(icsContent);
			if (parsed.isEmpty()) {
				throw new ConflictException("No all-day events were found in this file. Is it an .ics calendar file?");
			}
			return save(parsed, HolidaySource.ICS_IMPORT);
		}

		/** Holidays from..to (inclusive) by date, for marking them in schedules. */
		@Transactional(readOnly = true)
		public Map<LocalDate, String> namesBetween(LocalDate from, LocalDate to) {
			return holidays.findAllByOrderByDateAsc().stream()
					.filter(holiday -> !holiday.getDate().isBefore(from) && !holiday.getDate().isAfter(to))
					.collect(Collectors.toMap(Holiday::getDate, Holiday::getName, (first, second) -> first, TreeMap::new));
		}

		@Transactional
		public void delete(Long id) {
			Holiday holiday = holidays.findById(id).orElseThrow(() -> new NotFoundException("Holiday " + id + " not found."));
			ActivityLog.about(holiday.getName() + ", " + Dates.day(holiday.getDate()));
			holidays.delete(holiday);
		}

		/** Saves each day that isn't a holiday yet; the set also catches the same day twice in one file. */
		private HolidayChanges save(List<IcsHolidayParser.ParsedHoliday> days, HolidaySource source) {
			Set<LocalDate> taken = holidays.findAllDates();
			int added = 0;
			for (IcsHolidayParser.ParsedHoliday day : days) {
				if (taken.add(day.date())) {
					holidays.save(new Holiday(day.date(), day.name(), source));
					added++;
				}
			}
			if (added > 0) {
				events.publishEvent(new HolidaysAdded());
			}
			return new HolidayChanges(added, days.size() - added);
		}

	}

}
