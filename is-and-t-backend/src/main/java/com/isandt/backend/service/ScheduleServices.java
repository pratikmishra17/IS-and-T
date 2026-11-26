package com.isandt.backend.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.dto.CalendarDtos.SemesterResponse;
import com.isandt.backend.dto.Saved;
import com.isandt.backend.dto.ScheduleDtos.AvailabilityRequest;
import com.isandt.backend.dto.ScheduleDtos.ChangeRequest;
import com.isandt.backend.dto.ScheduleDtos.ChangeResponse;
import com.isandt.backend.dto.ScheduleDtos.ExceptionInfo;
import com.isandt.backend.dto.ScheduleDtos.ExceptionRequest;
import com.isandt.backend.dto.ScheduleDtos.Hours;
import com.isandt.backend.dto.ScheduleDtos.PendingRequest;
import com.isandt.backend.dto.ScheduleDtos.RequestInfo;
import com.isandt.backend.dto.ScheduleDtos.SemesterUsage;
import com.isandt.backend.dto.ScheduleDtos.ShiftsRequest;
import com.isandt.backend.dto.ScheduleDtos.StudentDay;
import com.isandt.backend.dto.ScheduleDtos.StudentSchedule;
import com.isandt.backend.dto.ScheduleDtos.StudentWeek;
import com.isandt.backend.dto.ScheduleDtos.TimeBlock;
import com.isandt.backend.dto.ScheduleDtos.Week;
import com.isandt.backend.dto.ScheduleDtos.WeekDay;
import com.isandt.backend.dto.ScheduleDtos.WeekShift;
import com.isandt.backend.entity.Admin;
import com.isandt.backend.entity.AvailabilityBlock.AvailabilityKind;
import com.isandt.backend.entity.AvailabilityBlock;
import com.isandt.backend.entity.KeptDay;
import com.isandt.backend.entity.ScheduleRequest.ScheduleRequestStatus;
import com.isandt.backend.entity.ScheduleRequest;
import com.isandt.backend.entity.Semester;
import com.isandt.backend.entity.ShiftChangeRequest.Block;
import com.isandt.backend.entity.ShiftChangeRequest.Scope;
import com.isandt.backend.entity.ShiftChangeRequest.Status;
import com.isandt.backend.entity.ShiftChangeRequest;
import com.isandt.backend.entity.ShiftException.ShiftExceptionType;
import com.isandt.backend.entity.ShiftException;
import com.isandt.backend.entity.ShiftPattern;
import com.isandt.backend.entity.Student;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.exception.ApiExceptionHandler.NotFoundException;
import com.isandt.backend.repo.Repositories.AdminRepository;
import com.isandt.backend.repo.Repositories.AvailabilityBlockRepository;
import com.isandt.backend.repo.Repositories.KeptDayRepository;
import com.isandt.backend.repo.Repositories.ScheduleRequestRepository;
import com.isandt.backend.repo.Repositories.ShiftChangeRepository;
import com.isandt.backend.repo.Repositories.ShiftExceptionRepository;
import com.isandt.backend.repo.Repositories.ShiftPatternRepository;
import com.isandt.backend.repo.Repositories.StudentRepository;
import com.isandt.backend.service.CalendarServices.HolidayService;
import com.isandt.backend.service.CalendarServices.SemesterService;
import com.isandt.backend.service.EmailSender.EmailMessage;
import com.isandt.backend.service.Events.ShiftsChanged;

/**
 * Everything about schedules and shifts.
 * <ul>
 * <li>AdminScheduleService: admins review hours and set shifts, extra shifts and days off.</li>
 * <li>StudentScheduleService: a student submits class times and the hours they'd like.</li>
 * <li>ShiftChangeService: requests to change hours, and approving them.</li>
 * <li>ShiftCalendar: works out who works when, from weekly shifts plus exceptions.</li>
 * <li>ShiftRules: the hour limits and checks shared by the above.</li>
 * <li>StudentSchedules: builds one student's schedule for a semester.</li>
 * <li>KeptDays: keeps past days as they were worked when weekly shifts change.</li>
 * <li>ScheduleEmails: the emails about schedules.</li>
 * </ul>
 */
public final class ScheduleServices {

	private ScheduleServices() {
	}

	/**
	 * The admin side: reviewing requests, setting weekly shifts, one-off changes, and the team week.
	 * Hard rules (overlaps, weekly shifts at weekends) block saving; soft rules (hour limit, classes, holidays) come
	 * back as warnings next to what was saved.
	 */
	@Service
	public static class AdminScheduleService {

		private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d", java.util.Locale.US);

		private final StudentRepository students;

		private final AdminRepository admins;

		private final SemesterService semesters;

		private final HolidayService holidays;

		private final ShiftPatternRepository patterns;

		private final ShiftExceptionRepository exceptions;

		private final ScheduleRequestRepository requests;

		private final StudentSchedules schedules;

		private final ShiftCalendar calendar;

		private final ScheduleEmails emails;

		private final Clock clock;

		private final ApplicationEventPublisher events;

		private final KeptDays keptDays;

		private final AvailabilityBlockRepository availability;

		private final ShiftChangeRepository shiftChanges;

		public AdminScheduleService(StudentRepository students, AdminRepository admins, SemesterService semesters,
				HolidayService holidays, ShiftPatternRepository patterns, ShiftExceptionRepository exceptions,
				ScheduleRequestRepository requests, StudentSchedules schedules, ShiftCalendar calendar,
				ScheduleEmails emails, Clock clock, ApplicationEventPublisher events, KeptDays keptDays,
				AvailabilityBlockRepository availability, ShiftChangeRepository shiftChanges) {
			this.students = students;
			this.admins = admins;
			this.semesters = semesters;
			this.holidays = holidays;
			this.patterns = patterns;
			this.exceptions = exceptions;
			this.requests = requests;
			this.schedules = schedules;
			this.calendar = calendar;
			this.emails = emails;
			this.clock = clock;
			this.events = events;
			this.keptDays = keptDays;
			this.availability = availability;
			this.shiftChanges = shiftChanges;
		}

		@Transactional(readOnly = true)
		public List<PendingRequest> pendingRequests() {
			return requests.findByStatusWithDetails(ScheduleRequestStatus.SUBMITTED).stream()
					.map(request -> new PendingRequest(request.getId(), request.getStudent().getId(),
							request.getStudent().getFirstName() + " " + request.getStudent().getLastName(),
							request.getSemester().getId(), request.getSemester().getName(), request.getSubmittedAt()))
					.toList();
		}

		@Transactional(readOnly = true)
		public StudentSchedule studentSchedule(Long studentId, Long semesterId) {
			return schedules.describe(student(studentId), semesters.find(semesterId));
		}

		/** What deleting this semester would delete with it, for the confirmation. */
		@Transactional(readOnly = true)
		public SemesterUsage semesterUsage(Long semesterId) {
			Semester semester = semesters.find(semesterId);
			List<ShiftPattern> weekly = patterns.findBySemesterIn(List.of(semester));
			return new SemesterUsage(weekly.stream().map(ShiftPattern::studentId).distinct().count(), weekly.size(),
					availability.countStudentsBySemester(semester), requests.countBySemester(semester), shiftChanges.countBySemester(semester));
		}

		/** Replaces the student's weekly shifts; with a requestId, also approves that request. */
		@Transactional
		public Saved<StudentSchedule> setShifts(Long studentId, Long semesterId, ShiftsRequest request, Long adminId) {
			Student student = student(studentId);
			Semester semester = semesters.find(semesterId);
			ShiftRules.check(request.shifts(), true, "Shift");

			keptDays.beforeNewWeek(student, semester); // past days keep the shifts they had
			patterns.deleteByStudentAndSemester(student, semester);
			patterns.flush();
			request.shifts().forEach(block -> patterns.save(new ShiftPattern(student, semester, block)));
			patterns.flush();

			if (request.requestId() != null) {
				ScheduleRequest pending = requests.findById(request.requestId())
						.filter(found -> found.getStudent().getId().equals(studentId) && found.getSemester().getId().equals(semesterId))
						.orElseThrow(() -> new NotFoundException("Request not found."));
				if (pending.getStatus() != ScheduleRequestStatus.SUBMITTED) {
					throw new ConflictException("This request has already been approved.");
				}
				List<TimeBlock> preferred = schedules.describe(student, semester).preferred();
				boolean changed = !sameBlocks(preferred, request.shifts());
				pending.approve(admins.getReferenceById(adminId), changed, Instant.now(clock));
				emails.approved(student, semester, request.shifts(), changed);
			}
			events.publishEvent(new ShiftsChanged(studentId));
			return new Saved<>(schedules.describe(student, semester), weeklyWarnings(student, semester, request.shifts()));
		}

		/** A day off or an extra shift on one date. */
		@Transactional
		public Saved<ExceptionInfo> addException(Long studentId, ExceptionRequest request, Long adminId) {
			Student student = student(studentId);
			LocalDate date = request.date();
			ActivityLog.about(student.getFirstName() + " " + student.getLastName() + ", " + date.format(DAY));
			boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
			if (weekend && request.type() == ShiftExceptionType.CANCEL) {
				throw new ConflictException("Weekends have no weekly shifts to call off. To undo an extra weekend shift, delete it.");
			}
			if (request.type() == ShiftExceptionType.CANCEL && (request.start() != null || request.end() != null)) {
				throw new ConflictException("A whole day off doesn't have times. For part of the day, choose \"Time off (hours)\".");
			}
			ShiftCalendar.Day day = calendar.on(studentId, date);
			List<String> warnings = new ArrayList<>();

			if (request.type() == ShiftExceptionType.CANCEL) {
				if (day.cancelled()) {
					throw new ConflictException(student.getFirstName() + " already has " + date.format(DAY) + " off.");
				}
				if (day.shifts().stream().noneMatch(shift -> !shift.extra())) {
					warnings.add(student.getFirstName() + " had no weekly shift on " + date.format(DAY) + " anyway.");
				}
			}
			else if (request.type() == ShiftExceptionType.OFF) {
				if (request.start() == null || request.end() == null || !request.end().isAfter(request.start())) {
					throw new ConflictException("Time off needs a start and an end, and the end must be after the start.");
				}
				TimeBlock off = new TimeBlock(date.getDayOfWeek(), request.start(), request.end());
				if (day.shifts().stream().noneMatch(shift -> off.overlaps(new TimeBlock(date.getDayOfWeek(), shift.start(), shift.end())))) {
					throw new ConflictException(student.getFirstName() + " isn't working then on " + date.format(DAY) + ".");
				}
			}
			else {
				if (request.start() == null || request.end() == null || !request.end().isAfter(request.start())) {
					throw new ConflictException("An extra shift needs a start and an end, and the end must be after the start.");
				}
				TimeBlock extra = new TimeBlock(date.getDayOfWeek(), request.start(), request.end());
				day.shifts().stream()
					.filter(shift -> extra.overlaps(new TimeBlock(date.getDayOfWeek(), shift.start(), shift.end())))
					.findFirst()
					.ifPresent(shift -> {
						throw new ConflictException(student.getFirstName() + " already works " + shift.start() + "–" + shift.end()
								+ " that day.");
					});
				warnings.addAll(extraShiftWarnings(student, date, extra));
			}
			ShiftException saved = exceptions.save(new ShiftException(student, request, admins.getReferenceById(adminId), Instant.now(clock)));
			exceptions.flush();
			events.publishEvent(new ShiftsChanged(studentId));
			return new Saved<>(ExceptionInfo.from(saved), warnings);
		}

		@Transactional
		public void deleteException(Long id) {
			ShiftException exception = exceptions.findById(id).orElseThrow(() -> new NotFoundException("Change not found."));
			ActivityLog.about(exception.describe());
			exceptions.delete(exception);
			exceptions.flush();
			events.publishEvent(new ShiftsChanged(exception.studentId()));
		}

		/** Monday to Sunday of the week containing the given date (this week if null), for every active student. */
		@Transactional(readOnly = true)
		public Week week(LocalDate anyDay) {
			if (anyDay == null) {
				anyDay = LocalDate.now(clock);
			}
			LocalDate monday = anyDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			LocalDate friday = monday.plusDays(6); // the whole week: weekends only have extra shifts, but they can
			List<Student> team = students.findAllByOrderByLastNameAscFirstNameAsc().stream().filter(Student::isActive).toList();
			Map<Long, Map<LocalDate, ShiftCalendar.Day>> shifts = calendar.between(team.stream().map(Student::getId).toList(),
					monday, friday);
			Map<LocalDate, String> holidayNames = holidays.namesBetween(monday, friday);
			Optional<Semester> semester = monday.datesUntil(friday.plusDays(1))
					.map(semesters::containing).flatMap(Optional::stream).findFirst();
			Integer limit = semester.map(Semester::getWeeklyHourLimit).orElse(null);

			List<WeekDay> days = monday.datesUntil(friday.plusDays(1)).map(date -> new WeekDay(date, holidayNames.get(date))).toList();
			List<StudentWeek> rows = team.stream().map(student -> {
				List<StudentDay> studentDays = days.stream().map(weekDay -> {
					ShiftCalendar.Day day = shifts.get(student.getId()).get(weekDay.date());
					return new StudentDay(weekDay.date(),
							day.shifts().stream().map(s -> new WeekShift(s.start(), s.end(), s.extra())).toList(), day.cancelled(),
							day.timeOff().stream().map(w -> new WeekShift(w.start(), w.end(), false)).toList());
				}).toList();
				double hours = studentDays.stream().flatMap(d -> d.shifts().stream())
						.mapToLong(s -> Duration.between(s.start(), s.end()).toMinutes()).sum() / 60.0;
				return new StudentWeek(student.getId(), student.getFirstName() + " " + student.getLastName(), studentDays, hours,
						limit != null && hours > limit);
			}).toList();
			return new Week(monday, days, rows, limit, semester.map(Semester::getName).orElse(null));
		}

		// ---- Warnings: things worth knowing that don't stop saving ----

		private List<String> weeklyWarnings(Student student, Semester semester, List<TimeBlock> shifts) {
			List<String> warnings = new ArrayList<>();
			double hours = ShiftRules.hours(shifts);
			if (hours > semester.getWeeklyHourLimit()) {
				warnings.add(student.getFirstName() + " is scheduled " + ShiftRules.formatHours(hours) + " h a week; the "
						+ semester.getName() + " limit is " + semester.getWeeklyHourLimit() + " h.");
			}
			List<TimeBlock> classes = schedules.classes(student, semester);
			for (TimeBlock shift : shifts) {
				classes.stream().filter(shift::overlaps).findFirst().ifPresent(
						cls -> warnings.add(shift.describe() + " overlaps " + student.getFirstName() + "'s class (" + cls.describe() + ")."));
			}
			List<Map.Entry<LocalDate, String>> onShiftDays = holidays.namesBetween(semester.getStartDate(), semester.getEndDate())
					.entrySet().stream()
					.filter(holiday -> shifts.stream().anyMatch(shift -> shift.day() == holiday.getKey().getDayOfWeek()))
					.toList();
			if (!onShiftDays.isEmpty()) {
				Map.Entry<LocalDate, String> first = onShiftDays.getFirst();
				warnings.add(onShiftDays.size() + " holiday" + (onShiftDays.size() == 1 ? " falls" : "s fall")
						+ " on scheduled days (first: " + first.getValue() + ", " + first.getKey().format(DAY)
						+ "). Weekly shifts don't apply on holidays; add an extra shift if someone should work.");
			}
			return warnings;
		}

		private List<String> extraShiftWarnings(Student student, LocalDate date, TimeBlock extra) {
			List<String> warnings = new ArrayList<>();
			String holiday = holidays.namesBetween(date, date).get(date);
			if (holiday != null) {
				warnings.add(date.format(DAY) + " is a holiday (" + holiday + "): weekly shifts are off, but this extra shift still counts.");
			}
			Optional<Semester> semester = semesters.containing(date);
			semester.ifPresent(s -> schedules.classes(student, s).stream().filter(extra::overlaps).findFirst()
					.ifPresent(cls -> warnings.add("This overlaps " + student.getFirstName() + "'s class (" + cls.describe() + ").")));
			semester.ifPresent(s -> {
				LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
				double hours = calendar.between(List.of(student.getId()), monday, monday.plusDays(6)).get(student.getId()).values()
						.stream().flatMap(day -> day.shifts().stream())
						.mapToLong(shift -> Duration.between(shift.start(), shift.end()).toMinutes()).sum() / 60.0
						+ extra.minutes() / 60.0;
				if (hours > s.getWeeklyHourLimit()) {
					warnings.add("That week " + student.getFirstName() + " will work " + ShiftRules.formatHours(hours)
							+ " h; the limit is " + s.getWeeklyHourLimit() + " h.");
				}
			});
			return warnings;
		}

		private static boolean sameBlocks(List<TimeBlock> a, List<TimeBlock> b) {
			return a.size() == b.size() && a.containsAll(b);
		}

		private Student student(Long id) {
			return students.findById(id).orElseThrow(() -> new NotFoundException("Student " + id + " not found."));
		}

	}

	/** The student side: entering class times and preferred hours, and submitting them for approval. */
	@Service
	public static class StudentScheduleService {

		private final StudentRepository students;

		private final AdminRepository admins;

		private final SemesterService semesters;

		private final AvailabilityBlockRepository availability;

		private final ScheduleRequestRepository requests;

		private final StudentSchedules schedules;

		private final ScheduleEmails emails;

		private final Clock clock;

		public StudentScheduleService(StudentRepository students, AdminRepository admins, SemesterService semesters,
				AvailabilityBlockRepository availability, ScheduleRequestRepository requests, StudentSchedules schedules,
				ScheduleEmails emails, Clock clock) {
			this.students = students;
			this.admins = admins;
			this.semesters = semesters;
			this.availability = availability;
			this.requests = requests;
			this.schedules = schedules;
			this.emails = emails;
			this.clock = clock;
		}

		public List<SemesterResponse> semesters() {
			return semesters.currentAndUpcoming();
		}

		@Transactional(readOnly = true)
		public StudentSchedule get(Long studentId, Long semesterId) {
			return schedules.describe(student(studentId), semesters.find(semesterId));
		}

		/** Replaces the student's class times and preferred hours for the semester. */
		@Transactional
		public StudentSchedule saveAvailability(Long studentId, Long semesterId, AvailabilityRequest request) {
			Student student = student(studentId);
			Semester semester = plannable(semesterId);
			ShiftRules.check(request.classes(), false, "Class");
			ShiftRules.check(request.preferred(), true, "Preferred hours");

			availability.deleteByStudentAndSemester(student, semester);
			availability.flush(); // run the DELETE before the INSERTs below
			request.classes().forEach(block -> availability.save(new AvailabilityBlock(student, semester, AvailabilityKind.CLASS, block)));
			request.preferred().forEach(block -> availability.save(new AvailabilityBlock(student, semester, AvailabilityKind.PREFERRED, block)));
			return schedules.describe(student, semester);
		}

		/** Asks the admins to plan shifts from the class times and/or preferred hours; submitting again while waiting just updates the time. */
		@Transactional
		public StudentSchedule submit(Long studentId, Long semesterId) {
			Student student = student(studentId);
			Semester semester = plannable(semesterId);
			StudentSchedule entered = schedules.describe(student, semester);
			if (entered.preferred().isEmpty() && entered.classes().isEmpty()) {
				throw new ConflictException("Add your class times, the hours you'd like to work, or both before submitting.");
			}

			requests.findFirstByStudentAndSemesterOrderBySubmittedAtDesc(student, semester)
					.filter(request -> request.getStatus() == ScheduleRequestStatus.SUBMITTED)
					.ifPresentOrElse(request -> request.resubmit(Instant.now(clock)),
							() -> requests.save(new ScheduleRequest(student, semester, Instant.now(clock))));
			emails.submitted(student, semester, admins.findAllByOrderByLastNameAscFirstNameAsc().stream()
					.filter(Admin::isActive).toList());
			return schedules.describe(student, semester);
		}

		private Semester plannable(Long semesterId) {
			Semester semester = semesters.find(semesterId);
			if (semester.getEndDate().isBefore(LocalDate.now(clock))) {
				throw new ConflictException(semester.getName() + " is over, so its hours can't be changed.");
			}
			return semester;
		}

		private Student student(Long id) {
			return students.findById(id).orElseThrow(() -> new NotFoundException("Student not found."));
		}

	}

	/**
	 * Students asking to change their shifts, and admins answering. Approving applies the change:
	 * <ul>
	 * <li>ONE_DAY: that date gets one-off changes. The weekly shift is called off for the day (CANCEL),
	 * any extra shifts already that day are replaced, and each new block becomes an extra shift.</li>
	 * <li>EVERY_WEEK: that weekday's weekly shifts are replaced by the new blocks from the request's date on.
	 * Earlier days keep the hours they had ({@link KeptDays}).</li>
	 * </ul>
	 */
	@Service
	public static class ShiftChangeService {

		private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US);

		private final ShiftChangeRepository changes;

		private final ShiftPatternRepository patterns;

		private final ShiftExceptionRepository exceptions;

		private final StudentRepository students;

		private final AdminRepository admins;

		private final SemesterService semesters;

		private final ShiftCalendar calendar;

		private final ApplicationEventPublisher events;

		private final Clock clock;

		private final KeptDays keptDays;

		public ShiftChangeService(ShiftChangeRepository changes, ShiftPatternRepository patterns, ShiftExceptionRepository exceptions,
				StudentRepository students, AdminRepository admins, SemesterService semesters, ShiftCalendar calendar,
				ApplicationEventPublisher events, Clock clock, KeptDays keptDays) {
			this.changes = changes;
			this.patterns = patterns;
			this.exceptions = exceptions;
			this.students = students;
			this.admins = admins;
			this.semesters = semesters;
			this.calendar = calendar;
			this.events = events;
			this.clock = clock;
			this.keptDays = keptDays;
		}

		// ---- Students ----

		@Transactional
		public ChangeResponse request(Long studentId, ChangeRequest request) {
			Student student = students.findById(studentId).orElseThrow(() -> new NotFoundException("Student not found."));
			LocalDate date = request.date();
			boolean weekend = date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY;
			if (weekend && request.scope() == Scope.EVERY_WEEK) {
				throw new ConflictException("Weekly shifts are Monday to Friday. For one weekend day, choose \"Only on\" that day.");
			}
			if (date.isBefore(LocalDate.now(clock))) {
				throw new ConflictException("That day has already passed.");
			}
			Semester semester = semesters.containing(date)
					.orElseThrow(() -> new ConflictException(date.format(DAY) + " isn't in a semester."));
			List<Block> blocks = request.hours().stream().map(hours -> new Block(hours.start(), hours.end()))
					.sorted((a, b) -> a.start().compareTo(b.start())).toList();
			ShiftRules.check(blocks.stream().map(block -> new TimeBlock(date.getDayOfWeek(), block.start(), block.end())).toList(),
					!weekend, "Shift");
			ShiftChangeRequest saved = changes.save(new ShiftChangeRequest(student, semester, request.scope(), date, blocks,
					request.note(), Instant.now(clock)));
			ActivityLog.about(describe(saved));
			return response(saved);
		}

		@Transactional(readOnly = true)
		public List<ChangeResponse> mine(Long studentId) {
			Student student = students.findById(studentId).orElseThrow(() -> new NotFoundException("Student not found."));
			return changes.findTop50ByStudentOrderBySubmittedAtDesc(student).stream().map(this::response).toList();
		}

		@Transactional
		public ChangeResponse withdraw(Long id, Long studentId) {
			ShiftChangeRequest change = find(id);
			if (!change.getStudent().getId().equals(studentId)) {
				throw new NotFoundException("Request not found.");
			}
			change.withdraw();
			ActivityLog.about(describe(change));
			return response(change);
		}

		// ---- Admins ----

		@Transactional(readOnly = true)
		public List<ChangeResponse> pending() {
			return changes.findByStatusOrderBySubmittedAtAsc(Status.PENDING).stream().map(this::response).toList();
		}

		@Transactional
		public ChangeResponse approve(Long id, Long adminId, String note) {
			ShiftChangeRequest change = find(id);
			change.review(true, admins.getReferenceById(adminId), note, Instant.now(clock));
			Student student = change.getStudent();
			if (change.getScope() == Scope.EVERY_WEEK) {
				keptDays.beforeWeekdayChange(student, change.getSemester(), change.getDay(), change.getDate());
				List<ShiftPattern> sameDay = patterns.findByStudentAndSemesterOrderByDayAscStartAsc(student, change.getSemester())
						.stream().filter(pattern -> pattern.toBlock().day() == change.getDay()).toList();
				patterns.deleteAll(sameDay);
				patterns.flush();
				change.timeBlocks().forEach(block -> patterns.save(new ShiftPattern(student, change.getSemester(), block)));
			}
			else {
				LocalDate date = change.getDate();
				String reason = "Asked for by " + student.getFirstName() + (change.getNote() == null ? "" : ": " + change.getNote());
				ShiftCalendar.Day day = calendar.on(student.getId(), date);
				// The new hours are the whole day: call off the weekly shift, and replace earlier extra shifts.
				exceptions.deleteAll(exceptions.findByStudentAndDateBetweenOrderByDateAsc(student, date, date).stream()
						.filter(existing -> existing.getType() == ShiftExceptionType.EXTRA).toList());
				if (!day.cancelled() && day.shifts().stream().anyMatch(shift -> !shift.extra())) {
					exceptions.save(new ShiftException(student, new ExceptionRequest(date, ShiftExceptionType.CANCEL, null, null, reason),
							admins.getReferenceById(adminId), Instant.now(clock)));
				}
				for (TimeBlock block : change.timeBlocks()) {
					exceptions.save(new ShiftException(student,
							new ExceptionRequest(date, ShiftExceptionType.EXTRA, block.start(), block.end(), reason),
							admins.getReferenceById(adminId), Instant.now(clock)));
				}
				exceptions.flush();
			}
			events.publishEvent(new ShiftsChanged(student.getId()));
			ActivityLog.about(describe(change));
			return response(change);
		}

		@Transactional
		public ChangeResponse decline(Long id, Long adminId, String note) {
			ShiftChangeRequest change = find(id);
			change.review(false, admins.getReferenceById(adminId), note, Instant.now(clock));
			ActivityLog.about(describe(change));
			return response(change);
		}

		@Transactional(readOnly = true)
		public long pendingCount() {
			return changes.countByStatus(Status.PENDING);
		}

		// ---- Helpers ----

		private ShiftChangeRequest find(Long id) {
			return changes.findById(id).orElseThrow(() -> new NotFoundException("Request not found."));
		}

		/** "Sam Lee, Thu Oct 29 only" or "Sam Lee, every Thursday", for the activity log. */
		private static String describe(ShiftChangeRequest change) {
			String who = change.getStudent().getFirstName() + " " + change.getStudent().getLastName();
			return who + ", " + (change.getScope() == Scope.ONE_DAY ? change.getDate().format(DAY) + " only"
					: "every " + change.getDay().getDisplayName(java.time.format.TextStyle.FULL, Locale.US));
		}

		private ChangeResponse response(ShiftChangeRequest change) {
			Student student = change.getStudent();
			List<Hours> current = change.getScope() == Scope.EVERY_WEEK
					? patterns.findByStudentAndSemesterOrderByDayAscStartAsc(student, change.getSemester()).stream()
							.map(ShiftPattern::toBlock).filter(block -> block.day() == change.getDay())
							.map(block -> new Hours(block.start(), block.end())).toList()
					: calendar.on(student.getId(), change.getDate()).shifts().stream()
							.map(shift -> new Hours(shift.start(), shift.end())).toList();
			return new ChangeResponse(change.getId(), student.getId(), student.getFirstName() + " " + student.getLastName(),
					change.getScope(), change.getDate(), change.getDay(),
					change.getBlocks().stream().map(block -> new Hours(block.start(), block.end())).toList(), current,
					change.getNote(), change.getStatus(), change.getSubmittedAt(), change.getReviewedAt(), change.getReviewNote(),
					change.getStatus() == Status.PENDING ? weekHoursAfter(change) : null,
					change.getStatus() == Status.PENDING ? change.getSemester().getWeeklyHourLimit() : null);
		}

		/**
		 * The hours in the student's week if this were approved: the new hours plus every other day.
		 * EVERY_WEEK is measured against their regular weekly shifts, ONE_DAY against that actual week.
		 */
		private double weekHoursAfter(ShiftChangeRequest change) {
			Student student = change.getStudent();
			long minutes = change.getBlocks().stream().mapToLong(block -> minutes(block.start(), block.end())).sum();
			if (change.getScope() == Scope.EVERY_WEEK) {
				minutes += patterns.findByStudentAndSemesterOrderByDayAscStartAsc(student, change.getSemester()).stream()
						.map(ShiftPattern::toBlock).filter(block -> block.day() != change.getDay())
						.mapToLong(block -> minutes(block.start(), block.end())).sum();
			}
			else {
				LocalDate monday = change.getDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
				Map<LocalDate, ShiftCalendar.Day> week = calendar.between(List.of(student.getId()), monday, monday.plusDays(6))
						.getOrDefault(student.getId(), Map.of());
				minutes += week.entrySet().stream().filter(day -> !day.getKey().equals(change.getDate()))
						.flatMap(day -> day.getValue().shifts().stream())
						.mapToLong(shift -> minutes(shift.start(), shift.end())).sum();
			}
			return minutes / 60.0;
		}

		private static long minutes(java.time.LocalTime start, java.time.LocalTime end) {
			return Duration.between(start, end).toMinutes();
		}

	}

	/**
	 * Answers "when does each student work on each date?". A student's shifts on a date are:
	 * <ol>
	 * <li>their weekly shifts for that weekday, if the date is inside a semester (or, for a kept day, the
	 * shifts saved for it before the weekly shifts changed: see {@link KeptDays}),</li>
	 * <li>none of those if the date has a day off (CANCEL) or is a holiday,</li>
	 * <li>plus any extra shifts (EXTRA) on that date,</li>
	 * <li>with any time off (OFF) cut out: 09:00–13:00 with 10:00–11:00 off becomes 09:00–10:00 and 11:00–13:00.</li>
	 * </ol>
	 * Apart from kept days, nothing is stored per date: it's worked out each time it's needed.
	 */
	@Component
	public static class ShiftCalendar {

		/** One shift on one date. extra = added for that date only, not part of the weekly pattern. */
		public record Shift(LocalTime start, LocalTime end, boolean extra) {
		}

		/** A stretch of time on one date. */
		public record Window(LocalTime start, LocalTime end) {
		}

		/** A student's day: their shifts (time off already cut out), whether it's a day off, and the time off. */
		public record Day(List<Shift> shifts, boolean cancelled, List<Window> timeOff) {

			public Day(List<Shift> shifts, boolean cancelled) {
				this(shifts, cancelled, List.of());
			}

		}

		private final SemesterService semesters;

		private final ShiftPatternRepository patterns;

		private final ShiftExceptionRepository exceptions;

		private final KeptDayRepository kept;

		private final HolidayService holidays;

		public ShiftCalendar(SemesterService semesters, ShiftPatternRepository patterns, ShiftExceptionRepository exceptions,
				KeptDayRepository kept, HolidayService holidays) {
			this.semesters = semesters;
			this.patterns = patterns;
			this.exceptions = exceptions;
			this.kept = kept;
			this.holidays = holidays;
		}

		/**
		 * Every listed student's shifts on every date from..to: student id → date → day. Five queries
		 * in total (semesters, weekly shifts, exceptions, kept days, holidays), however many students and days.
		 */
		@Transactional(readOnly = true)
		public Map<Long, Map<LocalDate, Day>> between(Collection<Long> studentIds, LocalDate from, LocalDate to) {
			List<Semester> inRange = semesters.overlapping(from, to);
			List<ShiftPattern> weekly = inRange.isEmpty() ? List.of() : patterns.findBySemesterIn(inRange);
			List<ShiftException> changes = exceptions.findByDateBetween(from, to);
			List<KeptDay> keptDays = kept.findByDateBetween(from, to);
			Map<LocalDate, String> holidayNames = holidays.namesBetween(from, to);

			Map<Long, Map<LocalDate, Day>> result = new HashMap<>();
			for (Long studentId : studentIds) {
				Map<LocalDate, Day> days = new HashMap<>();
				for (LocalDate date = from; !date.isAfter(to); date = date.plusDays(1)) {
					LocalDate day = date;
					Optional<Semester> semester = inRange.stream().filter(s -> s.contains(day)).findFirst();
					boolean cancelled = changes.stream().anyMatch(change -> change.studentId().equals(studentId)
							&& change.getDate().equals(day) && change.getType() == ShiftExceptionType.CANCEL);

					List<Shift> shifts = new ArrayList<>();
					if (semester.isPresent() && !cancelled && !holidayNames.containsKey(day)) {
						Optional<KeptDay> keptDay = keptDays.stream()
							.filter(k -> k.studentId().equals(studentId) && k.getDate().equals(day)).findFirst();
						if (keptDay.isPresent()) {
							keptDay.get().getShifts().forEach(h -> shifts.add(new Shift(h.start(), h.end(), false)));
						}
						else {
							weekly.stream()
								.filter(p -> p.studentId().equals(studentId) && p.semesterId().equals(semester.get().getId())
										&& p.toBlock().day() == day.getDayOfWeek())
								.forEach(p -> shifts.add(new Shift(p.toBlock().start(), p.toBlock().end(), false)));
						}
					}
					changes.stream()
						.filter(change -> change.studentId().equals(studentId) && change.getDate().equals(day)
								&& change.getType() == ShiftExceptionType.EXTRA)
						.forEach(change -> shifts.add(new Shift(change.getStart(), change.getEnd(), true)));
					List<Window> off = changes.stream()
						.filter(change -> change.studentId().equals(studentId) && change.getDate().equals(day)
								&& change.getType() == ShiftExceptionType.OFF)
						.map(change -> new Window(change.getStart(), change.getEnd()))
						.sorted(Comparator.comparing(Window::start))
						.toList();
					List<Shift> working = cutOut(shifts, off);
					working.sort(Comparator.comparing(Shift::start));
					days.put(day, new Day(List.copyOf(working), cancelled, off));
				}
				result.put(studentId, days);
			}
			return result;
		}

		/** The shifts with every time-off window removed; a shift can be split in two. */
		public static List<Shift> cutOut(List<Shift> shifts, List<Window> off) {
			List<Shift> result = new ArrayList<>(shifts);
			for (Window window : off) {
				List<Shift> next = new ArrayList<>();
				for (Shift shift : result) {
					if (!window.start().isBefore(shift.end()) || !shift.start().isBefore(window.end())) {
						next.add(shift); // no overlap
						continue;
					}
					if (shift.start().isBefore(window.start())) {
						next.add(new Shift(shift.start(), window.start(), shift.extra()));
					}
					if (window.end().isBefore(shift.end())) {
						next.add(new Shift(window.end(), shift.end(), shift.extra()));
					}
				}
				result = next;
			}
			return result;
		}

		/** One student's shifts on one date. */
		@Transactional(readOnly = true)
		public Day on(Long studentId, LocalDate date) {
			return between(List.of(studentId), date, date).get(studentId).get(date);
		}

	}

	/** The hard rules for weekly blocks: these block saving. (Soft rules come back as warnings.) */
	public static final class ShiftRules {

		private ShiftRules() {
		}

		/**
		 * Every block ends after it starts and no two blocks on the same day overlap. Shifts and
		 * preferred hours must also be Monday to Friday; classes may be any day.
		 */
		public static void check(List<TimeBlock> blocks, boolean weekdaysOnly, String what) {
			for (TimeBlock block : blocks) {
				if (!block.end().isAfter(block.start())) {
					throw new ConflictException(what + " " + block.describe() + ": the end must be after the start.");
				}
				if (weekdaysOnly && block.isWeekend()) {
					throw new ConflictException(what + " must be Monday to Friday (" + block.describe() + ").");
				}
			}
			for (int i = 0; i < blocks.size(); i++) {
				for (int j = i + 1; j < blocks.size(); j++) {
					if (blocks.get(i).overlaps(blocks.get(j))) {
						throw new ConflictException(what + " " + blocks.get(i).describe() + " and "
								+ blocks.get(j).describe() + " overlap.");
					}
				}
			}
		}

		public static double hours(List<TimeBlock> blocks) {
			return blocks.stream().mapToLong(TimeBlock::minutes).sum() / 60.0;
		}

		/** 7.5 → "7.5", 20.0 → "20". */
		public static String formatHours(double hours) {
			return hours == Math.rint(hours) ? String.valueOf((long) hours) : String.format("%.1f", hours);
		}

	}

	/** Builds one student's schedule for a semester; shared by the student and admin services. */
	@Component
	public static class StudentSchedules {

		private final SemesterService semesters;

		private final AvailabilityBlockRepository availability;

		private final ShiftPatternRepository patterns;

		private final ShiftExceptionRepository exceptions;

		private final ScheduleRequestRepository requests;

		public StudentSchedules(SemesterService semesters, AvailabilityBlockRepository availability, ShiftPatternRepository patterns,
				ShiftExceptionRepository exceptions, ScheduleRequestRepository requests) {
			this.semesters = semesters;
			this.availability = availability;
			this.patterns = patterns;
			this.exceptions = exceptions;
			this.requests = requests;
		}

		public StudentSchedule describe(Student student, Semester semester) {
			List<AvailabilityBlock> blocks = availability.findByStudentAndSemesterOrderByDayAscStartAsc(student, semester);
			List<TimeBlock> shifts = patterns.findByStudentAndSemesterOrderByDayAscStartAsc(student, semester).stream()
					.map(ShiftPattern::toBlock).toList();
			return new StudentSchedule(student.getId(), student.getFirstName() + " " + student.getLastName(),
					semesters.describe(semester), blocksOf(blocks, AvailabilityKind.CLASS),
					blocksOf(blocks, AvailabilityKind.PREFERRED), shifts, ShiftRules.hours(shifts),
					RequestInfo.from(requests.findFirstByStudentAndSemesterOrderBySubmittedAtDesc(student, semester).orElse(null)),
					exceptions.findByStudentAndDateBetweenOrderByDateAsc(student, semester.getStartDate(), semester.getEndDate())
						.stream().map(ExceptionInfo::from).toList());
		}

		public List<TimeBlock> classes(Student student, Semester semester) {
			return blocksOf(availability.findByStudentAndSemesterOrderByDayAscStartAsc(student, semester), AvailabilityKind.CLASS);
		}

		private static List<TimeBlock> blocksOf(List<AvailabilityBlock> blocks, AvailabilityKind kind) {
			return blocks.stream().filter(block -> block.getKind() == kind).map(AvailabilityBlock::toBlock).toList();
		}

	}

	/**
	 * Saves days before a student's weekly shifts change, so the change only affects the days it's
	 * meant to. Call it before the weekly shifts are replaced, inside the same transaction.
	 */
	@Component
	public static class KeptDays {

		private final KeptDayRepository kept;

		private final ShiftPatternRepository patterns;

		private final Clock clock;

		public KeptDays(KeptDayRepository kept, ShiftPatternRepository patterns, Clock clock) {
			this.kept = kept;
			this.patterns = patterns;
			this.clock = clock;
		}

		/**
		 * The admin is replacing the whole week from today: keep every past day as it was. Days from
		 * today on that were kept for a later "every week from ..." change follow the new week instead.
		 */
		public void beforeNewWeek(Student student, Semester semester) {
			LocalDate today = LocalDate.now(clock);
			keep(student, semester, semester.getStartDate(), today.minusDays(1), null);
			kept.deleteFrom(student, semester, today);
			kept.flush();
		}

		/**
		 * One weekday changes "every week from" a date: keep every past day, and that weekday on the
		 * days before the change starts (they keep the old hours).
		 */
		public void beforeWeekdayChange(Student student, Semester semester, DayOfWeek day, LocalDate from) {
			LocalDate today = LocalDate.now(clock);
			keep(student, semester, semester.getStartDate(), today.minusDays(1), null);
			keep(student, semester, today, from.minusDays(1), day);
			kept.flush();
		}

		/** Saves each date in from..to (inside the semester, and on the given weekday if any) not kept yet. */
		private void keep(Student student, Semester semester, LocalDate from, LocalDate to, DayOfWeek onlyDay) {
			LocalDate first = from.isBefore(semester.getStartDate()) ? semester.getStartDate() : from;
			LocalDate last = to.isAfter(semester.getEndDate()) ? semester.getEndDate() : to;
			if (last.isBefore(first)) {
				return;
			}
			List<TimeBlock> weekly = patterns.findByStudentAndSemesterOrderByDayAscStartAsc(student, semester).stream()
					.map(ShiftPattern::toBlock).toList();
			Set<LocalDate> already = kept.findByStudentAndSemester(student, semester).stream().map(KeptDay::getDate)
					.collect(Collectors.toSet());
			for (LocalDate date = first; !date.isAfter(last); date = date.plusDays(1)) {
				DayOfWeek weekday = date.getDayOfWeek();
				if (already.contains(date) || (onlyDay != null && weekday != onlyDay)
						|| weekday == DayOfWeek.SATURDAY || weekday == DayOfWeek.SUNDAY) {
					continue;
				}
				kept.save(new KeptDay(student, semester, date, weekly.stream().filter(block -> block.day() == weekday).toList()));
			}
		}

	}

	/** The wording of schedule emails. */
	@Component
	public static class ScheduleEmails {

		private final EmailSender sender;

		private final String frontendUrl;

		public ScheduleEmails(EmailSender sender, @Value("${app.frontend-url}") String frontendUrl) {
			this.sender = sender;
			this.frontendUrl = frontendUrl;
		}

		public void submitted(Student student, Semester semester, List<Admin> admins) {
			for (Admin admin : admins) {
				sender.send(new EmailMessage(admin.getEmail(), "Hours to approve: " + student.getFirstName() + " "
						+ student.getLastName(), """
						%s %s has submitted the hours they'd like to work in %s.

						Review them here: %s/admin/schedules""".formatted(student.getFirstName(), student.getLastName(),
						semester.getName(), frontendUrl)));
			}
		}

		public void approved(Student student, Semester semester, List<TimeBlock> shifts, boolean changed) {
			String list = shifts.isEmpty() ? "  (no shifts)"
					: shifts.stream().map(block -> "  " + block.describe()).collect(Collectors.joining("\n"));
			sender.send(new EmailMessage(student.getEmail(), "Your " + semester.getName() + " shifts", """
					Hi %s,

					Your hours for %s have been approved%s. These are your shifts every week:

					%s

					That's %s hours a week. You'll find them, and any tasks you're given, at %s/schedule""".formatted(
					student.getFirstName(), semester.getName(), changed ? " with some changes" : "", list,
					ShiftRules.formatHours(ShiftRules.hours(shifts)), frontendUrl)));
		}

	}

}
