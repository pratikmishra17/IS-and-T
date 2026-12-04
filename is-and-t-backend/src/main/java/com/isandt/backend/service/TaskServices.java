package com.isandt.backend.service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.isandt.backend.dto.InventoryDtos.PlannedItemResponse;
import com.isandt.backend.dto.Saved;
import com.isandt.backend.dto.TaskDtos.AssignRequest;
import com.isandt.backend.dto.TaskDtos.Backorder;
import com.isandt.backend.dto.TaskDtos.Candidate;
import com.isandt.backend.dto.TaskDtos.CreatedBy;
import com.isandt.backend.dto.TaskDtos.EventResponse;
import com.isandt.backend.dto.TaskDtos.HandOffRequest;
import com.isandt.backend.dto.TaskDtos.MyTasks;
import com.isandt.backend.dto.TaskDtos.OfferResponse;
import com.isandt.backend.dto.TaskDtos.OfferResult;
import com.isandt.backend.dto.TaskDtos.OutcomeRequest;
import com.isandt.backend.dto.TaskDtos.PendingReturnResponse;
import com.isandt.backend.dto.TaskDtos.Person;
import com.isandt.backend.dto.TaskDtos.TaskDetail;
import com.isandt.backend.dto.TaskDtos.TaskRequest;
import com.isandt.backend.dto.TaskDtos.TaskResponse;
import com.isandt.backend.dto.TaskDtos.TeamAccess;
import com.isandt.backend.dto.TaskDtos;
import com.isandt.backend.entity.Admin;
import com.isandt.backend.entity.PendingReturn;
import com.isandt.backend.entity.Student.TaskAccess;
import com.isandt.backend.entity.Student;
import com.isandt.backend.entity.Task.TaskStatus;
import com.isandt.backend.entity.Task.TaskType;
import com.isandt.backend.entity.Task;
import com.isandt.backend.entity.TaskEvent.TaskEventType;
import com.isandt.backend.entity.TaskEvent;
import com.isandt.backend.entity.TaskOffer;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.exception.ApiExceptionHandler.ForbiddenException;
import com.isandt.backend.exception.ApiExceptionHandler.NotFoundException;
import com.isandt.backend.repo.Repositories.AdminRepository;
import com.isandt.backend.repo.Repositories.PendingReturnRepository;
import com.isandt.backend.repo.Repositories.StudentRepository;
import com.isandt.backend.repo.Repositories.TaskEventRepository;
import com.isandt.backend.repo.Repositories.TaskOfferRepository;
import com.isandt.backend.repo.Repositories.TaskRepository;
import com.isandt.backend.service.CalendarServices.HolidayService;
import com.isandt.backend.service.EmailSender.EmailMessage;
import com.isandt.backend.service.Events.HolidaysAdded;
import com.isandt.backend.service.Events.ShiftsChanged;
import com.isandt.backend.service.Events.StudentUnavailable;
import com.isandt.backend.service.InventoryServices.ReservationService;
import com.isandt.backend.service.ScheduleServices.ShiftCalendar;
import com.isandt.backend.util.Utils.Dates;
import com.isandt.backend.util.Utils.TaskText;

/**
 * Everything about tasks.
 * <ul>
 * <li>AdminTaskService: admins plan, change, assign and cancel tasks.</li>
 * <li>StudentTaskService: a student sees and finishes their own tasks.</li>
 * <li>TeamTaskService: the shared Tasks &amp; Team page, offers to take a task, and task access.</li>
 * <li>TaskWorkflow: the steps the services above share (assign, take off, write history).</li>
 * <li>TaskAssigner: who can take a task, best first.</li>
 * <li>TaskAvailabilityListener: moves tasks when a student's shifts change.</li>
 * <li>PendingReturnService: things finished tasks are still waiting to get back.</li>
 * <li>TaskEmails: the emails about tasks.</li>
 * </ul>
 */
public final class TaskServices {

	private TaskServices() {
	}

	/** What admins do with tasks: plan, change, assign and cancel them, and follow up on backorders. */
	@Service
	public static class AdminTaskService {

		private final TaskRepository tasks;

		private final TaskEventRepository events;

		private final AdminRepository admins;

		private final StudentRepository students;

		private final ReservationService reservations;

		private final HolidayService holidays;

		private final TaskAssigner assigner;

		private final TaskWorkflow workflow;

		private final TaskEmails emails;

		private final Clock clock;

		private final ZoneId zone;

		public AdminTaskService(TaskRepository tasks, TaskEventRepository events, AdminRepository admins, StudentRepository students,
				ReservationService reservations, HolidayService holidays, TaskAssigner assigner, TaskWorkflow workflow,
				TaskEmails emails, Clock clock) {
			this.tasks = tasks;
			this.events = events;
			this.admins = admins;
			this.students = students;
			this.reservations = reservations;
			this.holidays = holidays;
			this.assigner = assigner;
			this.workflow = workflow;
			this.emails = emails;
			this.clock = clock;
			this.zone = clock.getZone();
		}

		/** Tasks starting from..to (inclusive, campus dates), optionally only one status. */
		@Transactional(readOnly = true)
		public List<TaskResponse> list(LocalDate from, LocalDate to, TaskStatus status) {
			List<Task> found = tasks.findStartingBetween(from.atStartOfDay(zone).toInstant(),
					to.plusDays(1).atStartOfDay(zone).toInstant()).stream()
					.filter(task -> status == null || task.getStatus() == status)
					.toList();
			Map<Long, List<PlannedItemResponse>> items = reservations.forTasks(found.stream().map(Task::getId).toList());
			return found.stream().map(task -> TaskResponse.from(task, zone, items.getOrDefault(task.getId(), List.of()))).toList();
		}

		@Transactional(readOnly = true)
		public TaskDetail detail(Long id) {
			Task task = find(id);
			List<EventResponse> history = events.findByTaskOrderByOccurredAtAscIdAsc(task).stream().map(EventResponse::from).toList();
			CreatedBy createdBy = history.stream().filter(event -> event.type() == TaskEventType.CREATED).findFirst()
					.map(event -> new CreatedBy(event.actor(), task.isCreatedByAdmin() ? "ADMIN" : "USER")).orElse(null);
			return new TaskDetail(workflow.describe(task), history, createdBy);
		}

		@Transactional
		public Saved<TaskResponse> create(TaskRequest request, Long adminId) {
			return create(request, adminName(adminId), admins.getReferenceById(adminId));
		}

		/**
		 * Creates a task as whoever is acting (actor is their name, for the task's history). createdBy
		 * is the admin who made it, or null when a student with edit access did.
		 */
		@Transactional
		public Saved<TaskResponse> create(TaskRequest request, String actor, Admin createdBy) {
			Task task = tasks.save(new Task(request, zone, createdBy));
			List<String> warnings = new ArrayList<>(reservations.reserve(task.getId(), request.items()));
			if (request.parentTaskId() != null) {
				Task parent = find(request.parentTaskId());
				reservations.resolveBackorders(parent.getId());
				workflow.record(parent, TaskEventType.EDITED, actor, "Follow-up deployment #" + task.getId() + " created for the backordered items");
			}
			workflow.record(task, TaskEventType.CREATED, actor,
					request.parentTaskId() == null ? null : "Follow-up of task #" + request.parentTaskId());
			warnings.addAll(dateWarnings(task));
			if (request.assignAutomatically()) {
				workflow.autoAssign(task, actor, Set.of()).ifPresent(warnings::add);
			}
			return new Saved<>(workflow.describe(task), warnings);
		}

		/** Edits a task; if its time changed and the assignee can't make the new time, someone else gets it. */
		@Transactional
		public Saved<TaskResponse> update(Long id, TaskRequest request, Long adminId) {
			return update(id, request, adminName(adminId));
		}

		/** The same, as whoever is acting (their name goes in the task's history). */
		@Transactional
		public Saved<TaskResponse> update(Long id, TaskRequest request, String actor) {
			Task task = find(id);
			task.requireOpen();
			Instant oldStart = task.getStartAt();
			int oldDuration = task.getDurationMinutes();
			task.update(request, zone);
			boolean rescheduled = !oldStart.equals(task.getStartAt()) || oldDuration != task.getDurationMinutes();
			workflow.record(task, rescheduled ? TaskEventType.RESCHEDULED : TaskEventType.EDITED, actor,
					rescheduled ? "Now " + Dates.day(task.date(zone)) + ", " + task.startTime(zone) + "–" + task.endTime(zone) : null);

			List<String> warnings = new ArrayList<>(reservations.reserve(task.getId(), request.items()));
			warnings.addAll(dateWarnings(task));
			if (rescheduled) {
				Student assignee = task.getAssignee();
				if (assignee == null) {
					workflow.autoAssign(task, actor, Set.of()).ifPresent(warnings::add);
				}
				else if (assigner.eligible(task, Set.of()).stream().anyMatch(s -> s.getId().equals(assignee.getId()))) {
					emails.rescheduled(assignee, task);
				}
				else {
					workflow.reassign(task, actor, "it was moved to a time they're not working or are busy");
				}
			}
			return new Saved<>(workflow.describe(task), warnings);
		}

		@Transactional
		public TaskResponse cancel(Long id, Long adminId) {
			return cancel(id, adminName(adminId));
		}

		@Transactional
		public TaskResponse cancel(Long id, String actor) {
			Task task = find(id);
			Student assignee = task.getAssignee();
			task.cancel();
			reservations.release(id);
			workflow.record(task, TaskEventType.CANCELLED, actor, null);
			if (assignee != null) {
				emails.cancelled(assignee, task);
			}
			return workflow.describe(task);
		}

		/** Every active student for an existing task; available ones (on shift and free) first. */
		@Transactional(readOnly = true)
		public List<Candidate> candidates(Long id) {
			Task task = find(id);
			return availability(task.date(zone), task.startTime(zone), task.endTime(zone), task.getId());
		}

		/** The same, for a task being written (not saved yet): who'd be free at this time. */
		@Transactional(readOnly = true)
		public List<Candidate> availability(LocalDate date, LocalTime start, int minutes, Long ignoreTaskId) {
			return availability(date, start, start.plusMinutes(minutes), ignoreTaskId);
		}

		private List<Candidate> availability(LocalDate date, LocalTime start, LocalTime end, Long ignoreTaskId) {
			return assigner.availability(date, start, end, ignoreTaskId).stream()
					.map(a -> new Candidate(a.student().getId(), TaskWorkflow.name(a.student()), a.problem() == null, a.problem()))
					.toList();
		}

		/** An admin's choice wins, even for someone not on shift; that only produces a warning. */
		@Transactional
		public Saved<TaskResponse> assign(Long id, AssignRequest request, Long adminId) {
			return assign(id, request, adminName(adminId));
		}

		/** The same, as whoever is acting: an admin, or a student with edit access. */
		@Transactional
		public Saved<TaskResponse> assign(Long id, AssignRequest request, String actor) {
			Task task = find(id);
			task.requireOpen();
			Student previous = task.getAssignee();
			List<String> warnings = new ArrayList<>();

			if (request.studentId() == null) {
				ActivityLog.about(task.getTitle() + " → nobody");
				if (previous != null) {
					task.unassign();
					workflow.record(task, TaskEventType.UNASSIGNED, actor, "Taken off " + TaskWorkflow.name(previous));
					if (request.tellStudent()) {
						emails.removed(previous, task, actor + " unassigned it");
					}
					tellAdmins(request, task, actor);
				}
				return new Saved<>(workflow.describe(task), warnings);
			}
			Student student = students.findById(request.studentId()).orElseThrow(() -> new NotFoundException("Student not found."));
			ActivityLog.about(task.getTitle() + " → " + TaskWorkflow.name(student));
			if (previous != null && previous.getId().equals(student.getId())) {
				return new Saved<>(workflow.describe(task), warnings);
			}
			String whyNot = assigner.whyNot(student, task); // worked out before the task is theirs, so it isn't "busy with itself"
			task.assignTo(student, false);
			workflow.record(task, TaskEventType.ASSIGNED, actor, "Assigned to " + TaskWorkflow.name(student)
					+ (whyNot == null ? "" : " (" + whyNot + ")"));
			if (request.tellStudent()) {
				emails.assigned(student, task);
				if (previous != null) {
					emails.removed(previous, task, actor + " gave it to someone else");
				}
			}
			tellAdmins(request, task, actor);
			if (whyNot != null) {
				warnings.add(whyNot);
			}
			return new Saved<>(workflow.describe(task), warnings);
		}

		private void tellAdmins(AssignRequest request, Task task, String actor) {
			if (request.tellAdmins()) {
				emails.assignedForAdmins(admins.findAllByOrderByLastNameAscFirstNameAsc().stream().filter(Admin::isActive).toList(),
						task, actor);
			}
		}

		/** Items completed deployments still owe, with the task that owes them. */
		@Transactional(readOnly = true)
		public List<Backorder> backorders() {
			var lines = reservations.backorders();
			Map<Long, Task> byId = tasks.findAllById(lines.stream().map(b -> b.taskId()).collect(Collectors.toSet())).stream()
					.collect(Collectors.toMap(Task::getId, Function.identity()));
			return lines.stream()
					.filter(line -> byId.containsKey(line.taskId()))
					.map(line -> new Backorder(line.plannedItemId(), line.itemName(), line.locationLabel(), line.missing(),
							line.availableNow(), workflow.describe(byId.get(line.taskId()))))
					.toList();
		}

		private List<String> dateWarnings(Task task) {
			List<String> warnings = new ArrayList<>();
			LocalDate date = task.date(zone);
			String holiday = holidays.namesBetween(date, date).get(date);
			if (holiday != null) {
				warnings.add(Dates.day(date) + " is a holiday (" + holiday + "): weekly shifts are off that day.");
			}
			if (task.getStartAt().isBefore(Instant.now(clock))) {
				warnings.add("This task starts in the past.");
			}
			if (!task.endsSameDay(zone)) {
				warnings.add("This task runs past midnight, so nobody can be on shift for all of it.");
			}
			return warnings;
		}

		private String adminName(Long adminId) {
			Admin admin = admins.findById(adminId).orElseThrow(() -> new NotFoundException("Admin not found."));
			return admin.getFirstName() + " " + admin.getLastName();
		}

		private Task find(Long id) {
			return tasks.findById(id).orElseThrow(() -> new NotFoundException("Task " + id + " not found."));
		}

	}

	/** What students do with tasks in the user portal: claim, opt out, hand off, complete. */
	@Service
	public static class StudentTaskService {

		private final TaskRepository tasks;

		private final StudentRepository students;

		private final ReservationService reservations;

		private final TaskAssigner assigner;

		private final TaskWorkflow workflow;

		private final TaskEmails emails;

		private final ZoneId zone;

		private final Clock clock;

		public StudentTaskService(TaskRepository tasks, StudentRepository students, ReservationService reservations,
				TaskAssigner assigner, TaskWorkflow workflow, TaskEmails emails, Clock clock) {
			this.tasks = tasks;
			this.students = students;
			this.reservations = reservations;
			this.assigner = assigner;
			this.workflow = workflow;
			this.emails = emails;
			this.clock = clock;
			this.zone = clock.getZone();
		}

		/** Your tasks from today on, unassigned tasks anyone can claim, and what you finished in the last two weeks. */
		@Transactional(readOnly = true)
		public MyTasks myTasks(Long studentId) {
			Student student = student(studentId);
			Instant today = LocalDate.now(clock).atStartOfDay(zone).toInstant();
			List<TaskResponse> upcoming = tasks.findForStudent(student, List.of(TaskStatus.ASSIGNED), today).stream()
					.map(workflow::describe).toList();
			List<Task> unassigned = tasks.findUnassignedFrom(today);
			List<TaskResponse> available = unassigned.stream().map(workflow::describe).toList();
			List<Long> duringMyShifts = unassigned.stream().filter(task -> assigner.isOnShiftForWholeTask(student, task))
					.map(Task::getId).toList();
			List<TaskResponse> recent = tasks.findForStudent(student, List.of(TaskStatus.COMPLETED, TaskStatus.NOT_COMPLETED),
					today.minusSeconds(14L * 24 * 3600)).stream()
					.sorted(Comparator.comparing(Task::getStartAt).reversed())
					.map(workflow::describe).toList();
			return new MyTasks(upcoming, available, duringMyShifts, recent);
		}

		/** The student's tasks (assigned or finished, not cancelled) starting from..to, campus dates, in time order. */
		@Transactional(readOnly = true)
		public List<TaskResponse> tasksBetween(Long studentId, LocalDate from, LocalDate to) {
			return tasks.findForStudent(student(studentId),
					List.of(TaskStatus.ASSIGNED, TaskStatus.COMPLETED, TaskStatus.NOT_COMPLETED), from.atStartOfDay(zone).toInstant())
					.stream()
					.filter(task -> task.getStartAt().isBefore(to.plusDays(1).atStartOfDay(zone).toInstant()))
					.map(workflow::describe)
					.toList();
		}

		/**
		 * Takes an unassigned task. Two students claiming at the same moment: the @Version column makes the
		 * second one fail (ApiExceptionHandler turns that into a clear 409).
		 */
		@Transactional
		public TaskResponse claim(Long taskId, Long studentId) {
			Student student = student(studentId);
			Task task = find(taskId);
			if (task.getStatus() != TaskStatus.UNASSIGNED) {
				throw new ConflictException("Someone already has this task.");
			}
			boolean onShift = assigner.isOnShiftForWholeTask(student, task);
			task.assignTo(student, !onShift);
			workflow.record(task, TaskEventType.CLAIMED, TaskWorkflow.name(student),
					onShift ? null : "Not on shift for the whole task");
			tasks.flush();
			return workflow.describe(task);
		}

		/** Gives the task back: the next eligible student gets it, otherwise it waits to be claimed. */
		@Transactional
		public TaskResponse optOut(Long taskId, Long studentId) {
			Task task = mine(taskId, studentId);
			Student student = task.getAssignee();
			task.unassign();
			workflow.record(task, TaskEventType.OPTED_OUT, TaskWorkflow.name(student), null);
			workflow.autoAssign(task, TaskWorkflow.SYSTEM, Set.of(studentId));
			return workflow.describe(task);
		}

		/** Colleagues who could take your task: on shift for all of it and free then. */
		@Transactional(readOnly = true)
		public List<Person> colleagues(Long taskId, Long studentId) {
			Task task = mine(taskId, studentId);
			return assigner.eligible(task, Set.of(studentId)).stream()
					.sorted(Comparator.comparing(Student::getLastName).thenComparing(Student::getFirstName))
					.map(s -> new Person(s.getId(), TaskWorkflow.name(s))).toList();
		}

		@Transactional
		public TaskResponse handOff(Long taskId, Long studentId, HandOffRequest request) {
			Task task = mine(taskId, studentId);
			Student from = task.getAssignee();
			Student to = assigner.eligible(task, Set.of(studentId)).stream()
					.filter(s -> s.getId().equals(request.studentId())).findFirst()
					.orElseThrow(() -> new ConflictException("That person isn't on shift for the whole task, or is busy then."));
			task.assignTo(to, false);
			workflow.record(task, TaskEventType.HANDED_OFF, TaskWorkflow.name(from), "To " + TaskWorkflow.name(to));
			emails.assigned(to, task);
			return workflow.describe(task);
		}

		/** Done: deducts the items really used; anything short is backordered for a follow-up. */
		@Transactional
		public TaskResponse complete(Long taskId, Long studentId, OutcomeRequest request) {
			Task task = mine(taskId, studentId);
			int backordered = reservations.fulfil(taskId, task.getTitle(), request.used() == null ? Map.of() : request.used(), task.getAssignee());
			task.complete(request.notes());
			String pending = workflow.stillToReturn(task, request.pending());
			String missing = backordered == 0 ? null : backordered + (backordered == 1 ? " item" : " items") + " backordered";
			workflow.record(task, TaskEventType.COMPLETED, TaskWorkflow.name(task.getAssignee()),
					missing == null ? pending : pending == null ? missing : missing + "; " + pending);
			return workflow.describe(task);
		}

		@Transactional
		public TaskResponse notCompleted(Long taskId, Long studentId, OutcomeRequest request) {
			Task task = mine(taskId, studentId);
			if (request.notes() == null || request.notes().isBlank()) {
				throw new ConflictException("Please say why the task couldn't be completed.");
			}
			reservations.release(taskId);
			task.notCompleted(request.notes());
			workflow.record(task, TaskEventType.NOT_COMPLETED, TaskWorkflow.name(task.getAssignee()), request.notes().trim());
			return workflow.describe(task);
		}

		private Task mine(Long taskId, Long studentId) {
			Task task = find(taskId);
			if (task.getStatus() != TaskStatus.ASSIGNED || !task.getAssignee().getId().equals(studentId)) {
				throw new ConflictException("This task isn't assigned to you.");
			}
			return task;
		}

		private Task find(Long id) {
			return tasks.findById(id).orElseThrow(() -> new NotFoundException("Task " + id + " not found."));
		}

		private Student student(Long id) {
			return students.findById(id).orElseThrow(() -> new NotFoundException("Student not found."));
		}

	}

	/**
	 * The student portal's Team page: every student sees the whole team's tasks; what else they may do
	 * depends on the access an admin gave them (TaskAccess). Also the "I can do this" offers, from both
	 * sides: students make them, admins accept or decline them.
	 */
	@Service
	public static class TeamTaskService {

		/** The most days one list may cover: a semester, with room to spare. */
		private static final long MAX_DAYS = 200;

		private final TaskRepository tasks;

		private final TaskOfferRepository offers;

		private final StudentRepository students;

		private final AdminRepository admins;

		private final AdminTaskService adminTasks;

		private final StudentTaskService studentTasks;

		private final ReservationService reservations;

		private final TaskWorkflow workflow;

		private final Clock clock;

		private final ZoneId zone;

		public TeamTaskService(TaskRepository tasks, TaskOfferRepository offers, StudentRepository students, AdminRepository admins,
				AdminTaskService adminTasks, StudentTaskService studentTasks, ReservationService reservations,
				TaskWorkflow workflow, Clock clock) {
			this.tasks = tasks;
			this.offers = offers;
			this.students = students;
			this.admins = admins;
			this.adminTasks = adminTasks;
			this.studentTasks = studentTasks;
			this.reservations = reservations;
			this.workflow = workflow;
			this.clock = clock;
			this.zone = clock.getZone();
		}

		@Transactional(readOnly = true)
		public TeamAccess access(Long studentId) {
			Student me = student(studentId);
			return new TeamAccess(me.getId(), TaskWorkflow.name(me), me.getTaskAccess());
		}

		// ---- Looking (everyone) ----

		@Transactional(readOnly = true)
		public List<TaskResponse> list(LocalDate from, LocalDate to) {
			if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
				throw new ConflictException("Pick at most " + MAX_DAYS + " days at a time.");
			}
			return adminTasks.list(from, to, null);
		}

		@Transactional(readOnly = true)
		public TaskDetail detail(Long taskId) {
			return adminTasks.detail(taskId);
		}

		// ---- "I can do this" (everyone) ----

		/** On a task nobody has, it's simply theirs (a claim); on someone else's, the admins get an offer. */
		@Transactional
		public OfferResult offer(Long taskId, Long studentId, String note) {
			Student me = student(studentId);
			Task task = find(taskId);
			task.requireOpen();
			ActivityLog.about(task.getTitle());
			if (task.getAssignee() != null && task.getAssignee().getId().equals(studentId)) {
				throw new ConflictException("This task is already yours.");
			}
			if (task.getStatus() == TaskStatus.UNASSIGNED) {
				return new OfferResult(true, studentTasks.claim(taskId, studentId), null);
			}
			if (offers.existsByTaskAndStudentAndStatus(task, me, TaskOffer.Status.PENDING)) {
				throw new ConflictException("You've already offered to take this task.");
			}
			TaskOffer offer = offers.save(new TaskOffer(task, me, note, Instant.now(clock)));
			return new OfferResult(false, workflow.describe(task), response(offer));
		}

		@Transactional
		public List<OfferResponse> myOffers(Long studentId) {
			closeStaleOffers();
			return offers.findTop50ByStudentOrderByCreatedAtDesc(student(studentId)).stream().map(this::response).toList();
		}

		@Transactional
		public OfferResponse withdrawOffer(Long offerId, Long studentId) {
			TaskOffer offer = offers.findById(offerId).filter(found -> found.getStudent().getId().equals(studentId))
					.orElseThrow(() -> new NotFoundException("Offer not found."));
			offer.close(TaskOffer.Status.WITHDRAWN, null, Instant.now(clock));
			ActivityLog.about(offer.getTask().getTitle());
			return response(offer);
		}

		// ---- Marking tasks done (COMPLETE and up, or the person who has it) ----

		@Transactional
		public TaskResponse complete(Long taskId, Long studentId, OutcomeRequest request) {
			return finish(taskId, studentId, request, true);
		}

		@Transactional
		public TaskResponse notCompleted(Long taskId, Long studentId, OutcomeRequest request) {
			if (request.notes() == null || request.notes().isBlank()) {
				throw new ConflictException("Please say why the task couldn't be completed.");
			}
			return finish(taskId, studentId, request, false);
		}

		/**
		 * Your own task goes the usual way. Someone else's stays theirs (the stock used is counted against
		 * them) and its history says who marked it; a task nobody had becomes yours.
		 */
		private TaskResponse finish(Long taskId, Long studentId, OutcomeRequest request, boolean done) {
			Task task = find(taskId);
			ActivityLog.about(task.getTitle());
			if (task.getAssignee() != null && task.getAssignee().getId().equals(studentId)) {
				return done ? studentTasks.complete(taskId, studentId, request) : studentTasks.notCompleted(taskId, studentId, request);
			}
			Student me = require(studentId, TaskAccess.COMPLETE);
			task.requireOpen();
			String detail;
			if (task.getAssignee() == null) {
				task.assignTo(me, false);
				detail = "It had nobody, so it's now " + me.getFirstName() + "'s";
			}
			else {
				detail = "For " + TaskWorkflow.name(task.getAssignee());
			}
			if (done) {
				int backordered = reservations.fulfil(taskId, task.getTitle(), request.used() == null ? Map.of() : request.used(), task.getAssignee());
				task.complete(request.notes());
				String pending = workflow.stillToReturn(task, request.pending());
				workflow.record(task, TaskEventType.COMPLETED, TaskWorkflow.name(me),
						detail + (backordered == 0 ? "" : "; " + backordered + (backordered == 1 ? " item" : " items") + " backordered")
								+ (pending == null ? "" : "; " + pending));
			}
			else {
				reservations.release(taskId);
				task.notCompleted(request.notes());
				workflow.record(task, TaskEventType.NOT_COMPLETED, TaskWorkflow.name(me), detail + ": " + request.notes().strip());
			}
			return workflow.describe(task);
		}

		// ---- Planning tasks (EDIT): the admin Planner's tools, as this student ----

		@Transactional
		public Saved<TaskResponse> create(TaskRequest request, Long studentId) {
			Student me = require(studentId, TaskAccess.EDIT);
			Saved<TaskResponse> saved = adminTasks.create(request, TaskWorkflow.name(me), null);
			ActivityLog.about(saved.result().title());
			return saved;
		}

		@Transactional
		public Saved<TaskResponse> update(Long taskId, TaskRequest request, Long studentId) {
			return adminTasks.update(taskId, request, TaskWorkflow.name(require(studentId, TaskAccess.EDIT)));
		}

		@Transactional
		public TaskResponse cancel(Long taskId, Long studentId) {
			return adminTasks.cancel(taskId, TaskWorkflow.name(require(studentId, TaskAccess.EDIT)));
		}

		@Transactional
		public Saved<TaskResponse> assign(Long taskId, AssignRequest request, Long studentId) {
			return adminTasks.assign(taskId, request, TaskWorkflow.name(require(studentId, TaskAccess.EDIT)));
		}

		@Transactional(readOnly = true)
		public List<Candidate> candidates(Long taskId, Long studentId) {
			require(studentId, TaskAccess.EDIT);
			return adminTasks.candidates(taskId);
		}

		@Transactional(readOnly = true)
		public List<Candidate> availability(LocalDate date, LocalTime start, int minutes, Long ignoreTaskId, Long studentId) {
			require(studentId, TaskAccess.EDIT);
			return adminTasks.availability(date, start, minutes, ignoreTaskId);
		}

		/** Throws unless this student has at least this access. */
		public Student require(Long studentId, TaskAccess needed) {
			Student me = student(studentId);
			if (!me.getTaskAccess().allows(needed)) {
				throw new ForbiddenException(needed == TaskAccess.EDIT
						? "You can look at tasks but not plan them. Ask an admin if you need to."
						: "You can look at tasks but not mark other people's done. Ask an admin if you need to.");
			}
			return me;
		}

		// ---- Admins: answering offers ----

		@Transactional
		public List<OfferResponse> pendingOffers() {
			closeStaleOffers();
			return offers.findByStatusOrderByCreatedAtAsc(TaskOffer.Status.PENDING).stream().map(this::response).toList();
		}

		/**
		 * Closes offers nobody needs to answer any more: their task was finished or cancelled, or it's
		 * already theirs. Tasks finish in many places (the student's Tasks page, the Team page, an admin
		 * cancelling, approved time off), so instead of each of those remembering, both offer lists
		 * tidy up here before they're shown.
		 */
		private void closeStaleOffers() {
			Instant now = Instant.now(clock);
			offers.findByStatusOrderByCreatedAtAsc(TaskOffer.Status.PENDING).stream().filter(TaskOffer::isStale)
					.forEach(offer -> offer.close(TaskOffer.Status.CLOSED, null, now));
		}

		/** The task becomes theirs; anyone else's offer for it is declined. */
		@Transactional
		public OfferResponse accept(Long offerId, Long adminId) {
			TaskOffer offer = offers.findById(offerId).orElseThrow(() -> new NotFoundException("Offer not found."));
			Instant now = Instant.now(clock);
			offer.close(TaskOffer.Status.ACCEPTED, admins.getReferenceById(adminId), now);
			adminTasks.assign(offer.getTask().getId(), new AssignRequest(offer.getStudent().getId()), adminId);
			offers.findByTaskAndStatus(offer.getTask(), TaskOffer.Status.PENDING)
					.forEach(other -> other.close(TaskOffer.Status.DECLINED, admins.getReferenceById(adminId), now));
			ActivityLog.about(offer.getTask().getTitle() + " → " + TaskWorkflow.name(offer.getStudent()));
			return response(offer);
		}

		@Transactional
		public OfferResponse decline(Long offerId, Long adminId) {
			TaskOffer offer = offers.findById(offerId).orElseThrow(() -> new NotFoundException("Offer not found."));
			offer.close(TaskOffer.Status.DECLINED, admins.getReferenceById(adminId), Instant.now(clock));
			ActivityLog.about(offer.getTask().getTitle() + " → " + TaskWorkflow.name(offer.getStudent()));
			return response(offer);
		}

		// ---- Helpers ----

		private OfferResponse response(TaskOffer offer) {
			Task task = offer.getTask();
			Student student = offer.getStudent();
			Candidate fit = offer.getStatus() == TaskOffer.Status.PENDING && task.getStatus().isOpen()
					? adminTasks.candidates(task.getId()).stream().filter(c -> c.id().equals(student.getId())).findFirst().orElse(null)
					: null;
			return new OfferResponse(offer.getId(), task.getId(), task.getTitle(), task.date(zone), task.startTime(zone),
					task.endTime(zone), task.getAssignee() == null ? null : TaskWorkflow.name(task.getAssignee()), student.getId(),
					TaskWorkflow.name(student), offer.getNote(), offer.getStatus(), offer.getCreatedAt(),
					fit != null && fit.eligible(), fit == null ? null : fit.note());
		}

		private Student student(Long id) {
			return students.findById(id).orElseThrow(() -> new NotFoundException("Student not found."));
		}

		private Task find(Long id) {
			return tasks.findById(id).orElseThrow(() -> new NotFoundException("Task " + id + " not found."));
		}

	}

	/**
	 * The steps several actions share: assign automatically, take a task off someone, write history,
	 * describe a task. Admin actions, student actions and the schedule listener all go through here,
	 * so they behave the same way.
	 */
	@Component
	public static class TaskWorkflow {

		public static final String SYSTEM = "System";

		private final TaskEventRepository events;

		private final TaskAssigner assigner;

		private final TaskEmails emails;

		private final ReservationService reservations;

		private final ZoneId zone;

		private final PendingReturnRepository pendingReturns;

		private final Clock clock;

		public TaskWorkflow(TaskEventRepository events, TaskAssigner assigner, TaskEmails emails, ReservationService reservations,
				Clock clock, PendingReturnRepository pendingReturns) {
			this.pendingReturns = pendingReturns;
			this.clock = clock;
			this.events = events;
			this.assigner = assigner;
			this.emails = emails;
			this.reservations = reservations;
			this.zone = clock.getZone();
		}

		public void record(Task task, TaskEventType type, String actor, String detail) {
			events.save(new TaskEvent(task, type, actor, detail));
		}

		/**
		 * A task marked done with things still to come back (an old laptop, an old PC...): keeps one line
		 * per thing for the admins' "Still to return" list. Returns the words for the task's history, or
		 * null when nothing is outstanding.
		 */
		public String stillToReturn(Task task, List<String> items) {
			if (items.isEmpty()) {
				return null;
			}
			items.forEach(item -> pendingReturns.save(new PendingReturn(task, item, Instant.now(clock))));
			return "Still to return: " + String.join(", ", items);
		}

		/**
		 * Gives the task to the best eligible student. If there's nobody, it stays unassigned and the
		 * students working at some point that day are emailed that they can claim it; the returned
		 * warning says so.
		 */
		public Optional<String> autoAssign(Task task, String actor, Set<Long> excluded) {
			List<Student> eligible = assigner.eligible(task, excluded);
			if (!eligible.isEmpty()) {
				Student student = eligible.getFirst();
				task.assignTo(student, false);
				record(task, TaskEventType.AUTO_ASSIGNED, actor, "Assigned to " + name(student));
				emails.assigned(student, task);
				return Optional.empty();
			}
			if (task.getStatus() == TaskStatus.ASSIGNED) {
				task.unassign();
			}
			List<Student> working = assigner.onShiftThatDay(task, excluded);
			record(task, TaskEventType.UNASSIGNED, actor, "Nobody is on shift for the whole task; waiting for someone to claim it");
			emails.available(working, task);
			return Optional.of("Nobody is on shift for the whole task, so it's unassigned."
					+ (working.isEmpty() ? " Nobody is working that day either." : " " + working.size()
							+ (working.size() == 1 ? " student" : " students") + " working that day were emailed that they can claim it."));
		}

		/** The assignee can no longer do the task: take it off them, tell them, and find someone else. */
		public void reassign(Task task, String actor, String reason) {
			Student previous = task.getAssignee();
			task.unassign();
			record(task, TaskEventType.UNASSIGNED, actor, name(previous) + ": " + reason);
			emails.removed(previous, task, reason);
			autoAssign(task, actor, Set.of(previous.getId()));
		}

		public TaskResponse describe(Task task) {
			return TaskResponse.from(task, zone, task.getId() == null ? List.of() : reservations.forTask(task.getId()));
		}

		public static String name(Student student) {
			return student.getFirstName() + " " + student.getLastName();
		}

	}

	/**
	 * Decides who can take a task. A student is eligible when they are active (with a password, so they
	 * can log in), on shift for the whole task, and not busy with another task at that time. The best
	 * candidate has the fewest tasks that day, then that week; ties are broken at random.
	 */
	@Component
	public static class TaskAssigner {

		private final StudentRepository students;

		private final TaskRepository tasks;

		private final ShiftCalendar shifts;

		private final ZoneId zone;

		public TaskAssigner(StudentRepository students, TaskRepository tasks, ShiftCalendar shifts, Clock clock) {
			this.students = students;
			this.tasks = tasks;
			this.shifts = shifts;
			this.zone = clock.getZone();
		}

		/** Eligible students for the task, best first. */
		public List<Student> eligible(Task task, Set<Long> excluded) {
			if (!task.endsSameDay(zone)) {
				return List.of();
			}
			LocalDate date = task.date(zone);
			List<Student> pool = students.findAllByOrderByLastNameAscFirstNameAsc().stream()
					.filter(s -> s.isActive() && s.getPasswordHash() != null && !excluded.contains(s.getId()))
					.toList();
			Map<Long, Map<LocalDate, ShiftCalendar.Day>> days = shifts.between(pool.stream().map(Student::getId).toList(), date, date);

			LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			List<Task> week = tasks.findStartingBetween(monday.atStartOfDay(zone).toInstant(),
					monday.plusWeeks(1).atStartOfDay(zone).toInstant()).stream()
					.filter(other -> !other.getId().equals(task.getId()) && other.getAssignee() != null
							&& other.getStatus() != TaskStatus.CANCELLED && other.getStatus() != TaskStatus.UNASSIGNED)
					.toList();
			Set<Long> busy = week.stream().filter(other -> other.getStatus() == TaskStatus.ASSIGNED && other.overlaps(task))
					.map(other -> other.getAssignee().getId()).collect(Collectors.toSet());
			Map<Long, Long> perWeek = week.stream().collect(Collectors.groupingBy(o -> o.getAssignee().getId(), Collectors.counting()));
			Map<Long, Long> perDay = week.stream().filter(o -> o.date(zone).equals(date))
					.collect(Collectors.groupingBy(o -> o.getAssignee().getId(), Collectors.counting()));

			List<Student> candidates = new ArrayList<>(pool.stream()
					.filter(s -> coversTask(days.get(s.getId()).get(date), task) && !busy.contains(s.getId()))
					.toList());
			Collections.shuffle(candidates); // random order first, so the stable sort below breaks ties randomly
			candidates.sort(Comparator.<Student>comparingLong(s -> perDay.getOrDefault(s.getId(), 0L))
					.thenComparingLong(s -> perWeek.getOrDefault(s.getId(), 0L)));
			return candidates;
		}

		/** One student's availability for a time: problem is null when they're free and on shift. */
		public record Availability(Student student, String problem) {
		}

		/**
		 * Every active student, with why they couldn't take a task at this time, if they couldn't:
		 * hasn't set a password (can't log in yet), not working that day, not on shift for the whole
		 * time, or busy with another task. Available students first, then by name. The admin may still
		 * pick anyone; this only says who'd be a good choice.
		 */
		public List<Availability> availability(LocalDate date, LocalTime start, LocalTime end, Long ignoreTaskId) {
			List<Student> pool = students.findAllByOrderByLastNameAscFirstNameAsc().stream().filter(Student::isActive).toList();
			Map<Long, Map<LocalDate, ShiftCalendar.Day>> days = shifts.between(pool.stream().map(Student::getId).toList(), date, date);
			Set<Long> busy = tasks.findStartingBetween(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant()).stream()
					.filter(other -> !other.getId().equals(ignoreTaskId) && other.getStatus() == TaskStatus.ASSIGNED && other.getAssignee() != null)
					.filter(other -> other.startTime(zone).isBefore(end) && start.isBefore(other.endTime(zone)))
					.map(other -> other.getAssignee().getId()).collect(Collectors.toSet());
			List<Availability> all = pool.stream().map(student -> {
				ShiftCalendar.Day day = days.get(student.getId()).get(date);
				String problem = null;
				if (student.getPasswordHash() == null) {
					problem = "hasn't set a password yet";
				}
				else if (day.shifts().isEmpty()) {
					problem = "not working that day";
				}
				else if (day.shifts().stream().noneMatch(shift -> !shift.start().isAfter(start) && !shift.end().isBefore(end))) {
					problem = "not on shift for the whole time";
				}
				else if (busy.contains(student.getId())) {
					problem = "has another task then";
				}
				return new Availability(student, problem);
			}).toList();
			return all.stream().sorted(Comparator.comparing((Availability a) -> a.problem() != null)).toList();
		}

		/**
		 * Why this student isn't a good pick for the task, as a sentence for the admin ("Sam isn't working
		 * on Wed, Nov 11."), or null if they are. Same checks as availability(), in the same order.
		 */
		public String whyNot(Student student, Task task) {
			String first = student.getFirstName();
			LocalDate date = task.date(zone);
			LocalTime start = task.startTime(zone);
			LocalTime end = task.endTime(zone);
			String day = date.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US));
			if (!student.isActive()) {
				return first + "'s account is disabled, so they can't log in to see this task.";
			}
			if (student.getPasswordHash() == null) {
				return first + " hasn't set a password yet, so they can't log in to see this task. Resend their link from Users.";
			}
			if (!task.endsSameDay(zone)) {
				return null; // the date warnings already say a task past midnight can't be covered
			}
			List<ShiftCalendar.Shift> shiftsThatDay = shifts.on(student.getId(), date).shifts();
			if (shiftsThatDay.isEmpty()) {
				return first + " isn't working on " + day + ".";
			}
			if (shiftsThatDay.stream().noneMatch(shift -> !shift.start().isAfter(start) && !shift.end().isBefore(end))) {
				String worked = shiftsThatDay.stream().map(shift -> shift.start() + "–" + shift.end()).collect(Collectors.joining(", "));
				return first + " works " + worked + " that day, which doesn't cover the whole task (" + start + "–" + end + ").";
			}
			return tasks.findStartingBetween(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant()).stream()
					.filter(other -> !other.getId().equals(task.getId()) && other.getStatus() == TaskStatus.ASSIGNED
							&& other.getAssignee() != null && other.getAssignee().getId().equals(student.getId()) && other.overlaps(task))
					.findFirst()
					.map(other -> first + " already has \"" + other.getTitle() + "\" then (" + other.startTime(zone) + "–" + other.endTime(zone) + ").")
					.orElse(null);
		}

		public boolean isOnShiftForWholeTask(Student student, Task task) {
			return task.endsSameDay(zone) && coversTask(shifts.on(student.getId(), task.date(zone)), task);
		}

		/** Students working at any time on the task's day: who to tell when a task needs someone. */
		public List<Student> onShiftThatDay(Task task, Set<Long> excluded) {
			LocalDate date = task.date(zone);
			List<Student> pool = students.findAllByOrderByLastNameAscFirstNameAsc().stream()
					.filter(s -> s.isActive() && s.getPasswordHash() != null && !excluded.contains(s.getId()))
					.toList();
			Map<Long, Map<LocalDate, ShiftCalendar.Day>> days = shifts.between(pool.stream().map(Student::getId).toList(), date, date);
			return pool.stream().filter(s -> !days.get(s.getId()).get(date).shifts().isEmpty()).toList();
		}

		private boolean coversTask(ShiftCalendar.Day day, Task task) {
			LocalTime start = task.startTime(zone);
			LocalTime end = task.endTime(zone);
			return day.shifts().stream().anyMatch(shift -> !shift.start().isAfter(start) && !shift.end().isBefore(end));
		}

	}

	/**
	 * Keeps assignments valid when a student's situation changes. Runs inside the same transaction as
	 * the change that published the event, so both are saved together or not at all.
	 */
	@Component
	public static class TaskAvailabilityListener {

		private final TaskRepository tasks;

		private final StudentRepository students;

		private final TaskAssigner assigner;

		private final TaskWorkflow workflow;

		private final Clock clock;

		public TaskAvailabilityListener(TaskRepository tasks, StudentRepository students, TaskAssigner assigner,
				TaskWorkflow workflow, Clock clock) {
			this.tasks = tasks;
			this.students = students;
			this.assigner = assigner;
			this.workflow = workflow;
			this.clock = clock;
		}

		/** Their shifts changed: any upcoming task no longer inside a shift goes to someone else. */
		@EventListener
		public void shiftsChanged(ShiftsChanged event) {
			students.findById(event.studentId()).ifPresent(student -> upcoming(event.studentId()).stream()
					.filter(task -> !assigner.isOnShiftForWholeTask(student, task))
					.forEach(task -> workflow.reassign(task, TaskWorkflow.SYSTEM, "their shifts changed and they're no longer working then")));
		}

		/** New holidays: weekly shifts are off those days, so re-check everyone's upcoming tasks. */
		@EventListener
		public void holidaysAdded(HolidaysAdded event) {
			students.findAll().stream().filter(Student::isActive).forEach(student -> shiftsChanged(new ShiftsChanged(student.getId())));
		}

		/** Disabled or removed: all their upcoming tasks go to someone else. */
		@EventListener
		public void studentUnavailable(StudentUnavailable event) {
			upcoming(event.studentId()).forEach(task -> workflow.reassign(task, TaskWorkflow.SYSTEM, event.reason()));
		}

		private List<Task> upcoming(Long studentId) {
			return students.findById(studentId)
					.map(student -> tasks.findForStudent(student, List.of(TaskStatus.ASSIGNED), Instant.now(clock)))
					.orElse(List.of());
		}

	}

	/** The admins' "Still to return" list: what finished tasks are still waiting to get back, and ticking it off. */
	@Service
	public static class PendingReturnService {

		private final PendingReturnRepository pending;

		private final TaskWorkflow workflow;

		private final AdminRepository admins;

		private final Clock clock;

		public PendingReturnService(PendingReturnRepository pending, TaskWorkflow workflow, AdminRepository admins,
				Clock clock) {
			this.pending = pending;
			this.workflow = workflow;
			this.admins = admins;
			this.clock = clock;
		}

		@Transactional(readOnly = true)
		public List<PendingReturnResponse> outstanding() {
			return pending.findOutstanding().stream().map(p -> PendingReturnResponse.from(p, clock)).toList();
		}

		/** It came back: off the list, and the task's history says so. */
		@Transactional
		public PendingReturnResponse markReturned(Long id, Long adminId) {
			PendingReturn item = pending.findById(id).orElseThrow(() -> new NotFoundException("That item isn't on the list."));
			if (item.getReturnedAt() != null) {
				throw new ConflictException("That was already marked as returned.");
			}
			String admin = admins.findById(adminId).map(a -> a.getFirstName() + " " + a.getLastName()).orElse("An admin");
			ActivityLog.about(item.getItem() + " for " + item.getTask().getTitle());
			item.markReturned(admin, Instant.now(clock));
			workflow.record(item.getTask(), TaskEventType.EDITED, admin, "Returned: " + item.getItem());
			return PendingReturnResponse.from(item, clock);
		}

	}

	/** The wording of task emails to students (and the one to admins about an assignment). */
	@Component
	public static class TaskEmails {

		private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE, MMMM d 'at' h:mm a");

		private final EmailSender sender;

		private final String frontendUrl;

		private final ZoneId zone;

		public TaskEmails(EmailSender sender, @Value("${app.frontend-url}") String frontendUrl, Clock clock) {
			this.sender = sender;
			this.frontendUrl = frontendUrl;
			this.zone = clock.getZone();
		}

		public void assigned(Student student, Task task) {
			send(student, "New task: " + task.getTitle(), "You've been assigned a " + kind(task) + ".", task);
		}

		public void rescheduled(Student student, Task task) {
			send(student, "Task moved: " + task.getTitle(), "This " + kind(task) + " has been rescheduled. The new details:", task);
		}

		public void removed(Student student, Task task, String reason) {
			send(student, "Task no longer yours: " + task.getTitle(), "This " + kind(task) + " is no longer assigned to you ("
					+ reason + ").", task);
		}

		public void cancelled(Student student, Task task) {
			send(student, "Task cancelled: " + task.getTitle(), "This " + kind(task) + " has been cancelled. Nothing to do.", task);
		}

		public void available(List<Student> students, Task task) {
			for (Student student : students) {
				send(student, "Task needs someone: " + task.getTitle(), "Nobody is assigned to this " + kind(task)
						+ " yet. If you can take it, claim it on your Tasks page.", task);
			}
		}

		/** Tells the admins who has a task now (when the person assigning chose to). */
		public void assignedForAdmins(List<Admin> admins, Task task, String actor) {
			String who = task.getAssignee() == null ? "nobody (it's unassigned now)"
					: task.getAssignee().getFirstName() + " " + task.getAssignee().getLastName();
			for (Admin admin : admins) {
				sender.send(new EmailMessage(admin.getEmail(), "Task assigned: " + task.getTitle(), """
						Hi %s,

						%s assigned this %s to %s.

						  %s
						  When:     %s (%d min)
						  Where:    %s

						See it on the Planner: %s/admin/planner""".formatted(admin.getFirstName(), actor, kind(task), who,
						task.getTitle(), task.getStartAt().atZone(zone).format(WHEN), task.getDurationMinutes(),
						task.getLocation(), frontendUrl)));
			}
		}

		private void send(Student student, String subject, String intro, Task task) {
			String employee = TaskText.employee(task.getEmployeeName(), task.getEmployeeEmail(), task.getEmployeePhone());
			String bring = TaskText.supplies(task.getSupplies().stream()
				.map(supply -> new TaskDtos.SupplyResponse(supply.getName(), supply.getQuantity())).toList());
			sender.send(new EmailMessage(student.getEmail(), subject, """
					Hi %s,

					%s

					  %s
					  When:     %s (%d min)
					  Where:    %s%s%s

					See your tasks: %s/tasks""".formatted(student.getFirstName(), intro, task.getTitle(),
					task.getStartAt().atZone(zone).format(WHEN), task.getDurationMinutes(), task.getLocation(),
					employee == null ? "" : "\n  Employee: " + employee,
					bring == null ? "" : "\n  Bring:    " + bring, frontendUrl)));
		}

		private static String kind(Task task) {
			return task.getType() == TaskType.DEPLOYMENT ? "deployment" : "fix";
		}

	}

}
