package com.isandt.backend.service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.dto.PortalDtos.FeedLink;
import com.isandt.backend.dto.PortalDtos.MyDay;
import com.isandt.backend.dto.PortalDtos.MyWeek;
import com.isandt.backend.dto.PortalDtos.MyWeekDay;
import com.isandt.backend.dto.PortalDtos.NextShift;
import com.isandt.backend.dto.PortalDtos.ShiftView;
import com.isandt.backend.dto.PortalDtos.StockLookup;
import com.isandt.backend.dto.PortalDtos.WeekHours;
import com.isandt.backend.dto.TaskDtos.TaskResponse;
import com.isandt.backend.entity.Semester;
import com.isandt.backend.entity.Student;
import com.isandt.backend.entity.Task.TaskStatus;
import com.isandt.backend.exception.ApiExceptionHandler.NotFoundException;
import com.isandt.backend.repo.Repositories.StudentRepository;
import com.isandt.backend.service.CalendarServices.HolidayService;
import com.isandt.backend.service.CalendarServices.SemesterService;
import com.isandt.backend.service.InventoryServices.ItemService;
import com.isandt.backend.service.ScheduleServices.ShiftCalendar;
import com.isandt.backend.service.ScheduleServices.StudentScheduleService;
import com.isandt.backend.service.TaskServices.StudentTaskService;
import com.isandt.backend.util.Utils.IcsWriter;
import com.isandt.backend.util.Utils.TaskText;

/**
 * A student's own portal: today and this week (MyPortalService) and the calendar feed (CalendarFeedService).
 */
public final class PortalServices {

	private PortalServices() {
	}

	/**
	 * The student's Home and My week pages. This package only combines what the schedule, task and
	 * calendar packages already know, so none of those has to depend on the others for it.
	 */
	@Service
	public static class MyPortalService {

		/** How far ahead "next up" looks. */
		private static final int LOOK_AHEAD_DAYS = 14;

		private final ShiftCalendar shifts;

		private final SemesterService semesters;

		private final HolidayService holidays;

		private final StudentTaskService tasks;

		private final StudentScheduleService schedules;

		private final ItemService items;

		private final Clock clock;

		public MyPortalService(ShiftCalendar shifts, SemesterService semesters, HolidayService holidays, StudentTaskService tasks,
				StudentScheduleService schedules, ItemService items, Clock clock) {
			this.shifts = shifts;
			this.semesters = semesters;
			this.holidays = holidays;
			this.tasks = tasks;
			this.schedules = schedules;
			this.items = items;
			this.clock = clock;
		}

		@Transactional(readOnly = true)
		public MyDay today(Long studentId) {
			LocalDate today = LocalDate.now(clock);
			MyWeek week = week(studentId, today);
			MyWeekDay day = week.days().stream().filter(d -> d.date().equals(today)).findFirst().orElseThrow();
			Optional<Semester> semester = semesters.containing(today);
			long upForGrabs = tasks.myTasks(studentId).available().stream().filter(task -> task.date().equals(today)).count();
			var schedule = semester.map(s -> schedules.get(studentId, s.getId()));
			return new MyDay(today, day.holiday(), day.dayOff(), day.shifts(), day.tasks(), (int) upForGrabs, week.hours(),
					week.weeklyHourLimit(), week.semesterName(), schedule.map(s -> s.request()).orElse(null),
					nextShift(studentId, today), nextTask(studentId, today), schedule.map(s -> !s.shifts().isEmpty()).orElse(false));
		}

		/** The next shift that hasn't ended yet, looking two weeks ahead. */
		private NextShift nextShift(Long studentId, LocalDate today) {
			LocalTime now = LocalTime.now(clock);
			Map<LocalDate, ShiftCalendar.Day> ahead = shifts.between(List.of(studentId), today, today.plusDays(LOOK_AHEAD_DAYS)).get(studentId);
			return ahead.entrySet().stream().sorted(Map.Entry.comparingByKey())
					.flatMap(entry -> entry.getValue().shifts().stream()
							.filter(shift -> entry.getKey().isAfter(today) || shift.end().isAfter(now))
							.map(shift -> new NextShift(entry.getKey(), shift.start(), shift.end(), shift.extra())))
					.findFirst().orElse(null);
		}

		/** The next of their tasks that hasn't ended yet, looking two weeks ahead. */
		private TaskResponse nextTask(Long studentId, LocalDate today) {
			LocalTime now = LocalTime.now(clock);
			return tasks.tasksBetween(studentId, today, today.plusDays(LOOK_AHEAD_DAYS)).stream()
					.filter(task -> task.status() == TaskStatus.ASSIGNED && (task.date().isAfter(today) || task.endTime().isAfter(now)))
					.min(Comparator.comparing(TaskResponse::date).thenComparing(TaskResponse::startTime))
					.orElse(null);
		}

		/** Monday to Sunday of the week containing the given day (this week if null). */
		@Transactional(readOnly = true)
		public MyWeek week(Long studentId, LocalDate anyDay) {
			LocalDate monday = (anyDay == null ? LocalDate.now(clock) : anyDay).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			LocalDate friday = monday.plusDays(6); // weekends can have extra shifts and tasks
			Map<LocalDate, ShiftCalendar.Day> days = shifts.between(List.of(studentId), monday, friday).get(studentId);
			Map<LocalDate, String> holidayNames = holidays.namesBetween(monday, friday);
			List<TaskResponse> weekTasks = tasks.tasksBetween(studentId, monday, friday);
			Optional<Semester> semester = monday.datesUntil(friday.plusDays(1)).map(semesters::containing)
					.flatMap(Optional::stream).findFirst();

			List<MyWeekDay> weekDays = new ArrayList<>();
			for (LocalDate date = monday; !date.isAfter(friday); date = date.plusDays(1)) {
				LocalDate day = date;
				ShiftCalendar.Day shiftDay = days.get(day);
				weekDays.add(new MyWeekDay(day, holidayNames.get(day), shiftDay.cancelled(), views(shiftDay),
						shiftDay.timeOff().stream().map(w -> new ShiftView(w.start(), w.end(), false)).toList(),
						weekTasks.stream().filter(task -> task.date().equals(day)).toList()));
			}
			return new MyWeek(monday, weekDays, hours(days.values()), semester.map(Semester::getWeeklyHourLimit).orElse(null),
					semester.map(Semester::getName).orElse(null));
		}

		/** Scheduled hours for every week of the semester, for the "hours by week" table. */
		@Transactional(readOnly = true)
		public List<WeekHours> semesterHours(Long studentId, Long semesterId) {
			Semester semester = semesters.find(semesterId);
			Map<LocalDate, ShiftCalendar.Day> days = shifts.between(List.of(studentId), semester.getStartDate(),
					semester.getEndDate()).get(studentId);
			List<WeekHours> weeks = new ArrayList<>();
			LocalDate monday = semester.getStartDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			for (; !monday.isAfter(semester.getEndDate()); monday = monday.plusWeeks(1)) {
				LocalDate start = monday;
				weeks.add(new WeekHours(start, hours(days.entrySet().stream()
						.filter(e -> !e.getKey().isBefore(start) && e.getKey().isBefore(start.plusWeeks(1)))
						.map(Map.Entry::getValue).toList())));
			}
			return weeks;
		}

		/** Everything in stock (archived items left out), for the student's read-only lookup. */
		@Transactional(readOnly = true)
		public List<StockLookup> stock() {
			return items.list().stream().filter(item -> !item.archived())
					.map(item -> new StockLookup(item.id(), item.name(), item.categoryName(), item.manufacturer(), item.model(),
							item.attributes(), item.available(),
							item.stock().stream().map(s -> new StockLookup.Room(s.label(), s.quantity())).toList()))
					.toList();
		}

		private static List<ShiftView> views(ShiftCalendar.Day day) {
			return day.shifts().stream().map(s -> new ShiftView(s.start(), s.end(), s.extra())).toList();
		}

		private static double hours(Collection<ShiftCalendar.Day> days) {
			return days.stream().flatMap(day -> day.shifts().stream())
					.mapToLong(shift -> Duration.between(shift.start(), shift.end()).toMinutes()).sum() / 60.0;
		}

	}

	/**
	 * Each student's private calendar feed: their shifts and tasks from two weeks ago to eight weeks
	 * ahead, which Google/Apple Calendar re-fetch regularly, so changes show up on their phone.
	 */
	@Service
	public static class CalendarFeedService {

		private final StudentRepository students;

		private final ShiftCalendar shifts;

		private final StudentTaskService tasks;

		private final String frontendUrl;

		private final Clock clock;

		private final ZoneId zone;

		private final SecureRandom random = new SecureRandom();

		public CalendarFeedService(StudentRepository students, ShiftCalendar shifts, StudentTaskService tasks,
				@Value("${app.frontend-url}") String frontendUrl, Clock clock) {
			this.students = students;
			this.shifts = shifts;
			this.tasks = tasks;
			this.frontendUrl = frontendUrl;
			this.clock = clock;
			this.zone = clock.getZone();
		}

		/** The student's link, created the first time they ask. */
		@Transactional
		public FeedLink link(Long studentId) {
			Student student = student(studentId);
			if (student.getCalendarToken() == null) {
				student.changeCalendarToken(newToken());
			}
			return linkFor(student);
		}

		/** A new link; the old one stops working (for example if it was shared by mistake). */
		@Transactional
		public FeedLink regenerate(Long studentId) {
			Student student = student(studentId);
			student.changeCalendarToken(newToken());
			return linkFor(student);
		}

		/** The .ics file for a token. An unknown token gets "not found", revealing nothing. */
		@Transactional(readOnly = true)
		public String feed(String token) {
			Student student = students.findByCalendarToken(token).orElseThrow(() -> new NotFoundException("Calendar not found."));
			LocalDate from = LocalDate.now(clock).minusWeeks(2);
			LocalDate to = LocalDate.now(clock).plusWeeks(8);
			IcsWriter ics = new IcsWriter("IS&T: " + student.getFirstName() + "'s shifts and tasks", Instant.now(clock));

			Map<LocalDate, ShiftCalendar.Day> days = shifts.between(List.of(student.getId()), from, to).get(student.getId());
			days.forEach((date, day) -> day.shifts().forEach(shift -> ics.event(
					"shift-" + student.getId() + "-" + date + "-" + shift.start() + "@isandt",
					date.atTime(shift.start()).atZone(zone).toInstant(), date.atTime(shift.end()).atZone(zone).toInstant(),
					shift.extra() ? "IS&T extra shift" : "IS&T shift", null, null)));

			for (TaskResponse task : tasks.tasksBetween(student.getId(), from, to)) {
				if (task.status() == TaskStatus.ASSIGNED || task.status() == TaskStatus.COMPLETED) {
					ics.event("task-" + task.id() + "@isandt",
							task.date().atTime(task.startTime()).atZone(zone).toInstant(),
							task.date().atTime(task.endTime()).atZone(zone).toInstant(),
							(task.status() == TaskStatus.COMPLETED ? "✓ " : "") + task.title(),
							task.location(), details(task));
				}
			}
			return ics.finish();
		}

		private FeedLink linkFor(Student student) {
			String url = frontendUrl + "/api/calendar/" + student.getCalendarToken() + ".ics";
			return new FeedLink(url, url.replaceFirst("^https?://", "webcal://"));
		}

		private String newToken() {
			byte[] bytes = new byte[24];
			random.nextBytes(bytes);
			return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		}

		private Student student(Long id) {
			return students.findById(id).orElseThrow(() -> new NotFoundException("Student not found."));
		}

		/** The event's notes: the employee, what to bring, the description, and a link to the task. */
		private String details(TaskResponse task) {
			String employee = TaskText.employee(task.employee().name(), task.employee().email(), task.employee().phone());
			String bring = TaskText.supplies(task.supplies());
			StringBuilder text = new StringBuilder();
			if (employee != null) {
				text.append("Employee: ").append(employee).append('\n');
			}
			if (bring != null) {
				text.append("Bring: ").append(bring).append('\n');
			}
			if (task.description() != null) {
				text.append(task.description()).append('\n');
			}
			return text.append(frontendUrl).append("/tasks").toString();
		}

	}

}
