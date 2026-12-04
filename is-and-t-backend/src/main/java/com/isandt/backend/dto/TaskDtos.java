package com.isandt.backend.dto;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonFormat;

import com.isandt.backend.dto.InventoryDtos.PlannedItemResponse;
import com.isandt.backend.dto.InventoryDtos.PlannedLine;
import com.isandt.backend.entity.PendingReturn;
import com.isandt.backend.entity.Student.TaskAccess;
import com.isandt.backend.entity.Task.TaskStatus;
import com.isandt.backend.entity.Task.TaskType;
import com.isandt.backend.entity.Task;
import com.isandt.backend.entity.TaskEvent.TaskEventType;
import com.isandt.backend.entity.TaskEvent;
import com.isandt.backend.entity.TaskOffer;
import com.isandt.backend.service.TaskServices.TaskWorkflow;

/**
 * Request and response shapes for tasks: what the endpoints read from JSON and send back.
 */
public final class TaskDtos {

	private TaskDtos() {
	}

	public record Person(Long id, String name) {
	}

	/** Who the task is for. Every field may be empty. */
	public record Employee(String name, String email, String phone) {
	}

	/** Something to bring. */
	public record SupplyResponse(String name, int quantity) {
	}

	/** A task. date/startTime/endTime are campus time, ready to display. */
	public record TaskResponse(Long id, TaskType type, String title, String description, LocalDate date,
			@JsonFormat(pattern = "HH:mm") java.time.LocalTime startTime,
			@JsonFormat(pattern = "HH:mm") java.time.LocalTime endTime, int durationMinutes, String location,
			Employee employee, List<SupplyResponse> supplies, TaskStatus status, Person assignee, boolean claimedOffShift,
			String outcomeNotes, Instant finishedAt, Long parentTaskId, List<PlannedItemResponse> items) {

		public static TaskResponse from(Task task, ZoneId zone, List<PlannedItemResponse> items) {
			Person assignee = task.getAssignee() == null ? null
					: new Person(task.getAssignee().getId(), task.getAssignee().getFirstName() + " " + task.getAssignee().getLastName());
			return new TaskResponse(task.getId(), task.getType(), task.getTitle(), task.getDescription(), task.date(zone),
					task.startTime(zone), task.endTime(zone), task.getDurationMinutes(), task.getLocation(),
					new Employee(task.getEmployeeName(), task.getEmployeeEmail(), task.getEmployeePhone()),
					task.getSupplies().stream().map(s -> new SupplyResponse(s.getName(), s.getQuantity())).toList(),
					task.getStatus(), assignee, task.isClaimedOffShift(), task.getOutcomeNotes(), task.getFinishedAt(),
					task.getParentTaskId(), items);
		}

	}

	public record EventResponse(TaskEventType type, String actor, String detail, Instant occurredAt) {

		public static EventResponse from(TaskEvent event) {
			return new EventResponse(event.getType(), event.getActor(), event.getDetail(), event.getOccurredAt());
		}

	}

	/** Who made a task: their name, and whether they did it as an ADMIN or a USER (a student with edit access). */
	public record CreatedBy(String name, String role) {
	}

	/** A task with its full history and who created it, for the detail view. */
	public record TaskDetail(TaskResponse task, List<EventResponse> history, CreatedBy createdBy) {
	}

	/**
	 * Someone a task could go to. eligible = on shift for the whole task and free at that time;
	 * otherwise note says why not ("not on shift for the whole time"). Anyone can still be chosen.
	 */
	public record Candidate(Long id, String name, boolean eligible, String note) {
	}

	/**
	 * A student's own task lists in the user portal. availableDuringMyShifts: ids of the available
	 * tasks that fall entirely inside one of this student's shifts.
	 */
	public record MyTasks(List<TaskResponse> upcoming, List<TaskResponse> available, List<Long> availableDuringMyShifts,
			List<TaskResponse> recent) {
	}

	/** A backordered item with the task that still owes it. */
	public record Backorder(Long plannedItemId, String itemName, String locationLabel, int missing, int availableNow,
			TaskResponse task) {
	}

	/**
	 * An admin (or a student with edit access) assigning a task to a student, or unassigning it
	 * (studentId null). The person assigning chooses who is told by email: the students involved
	 * (notifyStudent, the default) and/or every active admin (notifyAdmins, off by default).
	 */
	public record AssignRequest(Long studentId, Boolean notifyStudent, Boolean notifyAdmins) {

		/** Assigning with the usual emails: the students are told, the admins aren't. */
		public AssignRequest(Long studentId) {
			this(studentId, null, null);
		}

		public boolean tellStudent() {
			return notifyStudent == null || notifyStudent;
		}

		public boolean tellAdmins() {
			return notifyAdmins != null && notifyAdmins;
		}

	}

	/** A student handing their task to a colleague. */
	public record HandOffRequest(@NotNull Long studentId) {
	}

	/**
	 * Finishing a task. used: planned item id → how many were really used (missing entries mean "all of
	 * them"). For "couldn't complete", notes are required (checked in the service). stillToReturn: when
	 * it's done but something hasn't come back yet ("Old laptop", "Old PC"...); empty or null if nothing.
	 */
	public record OutcomeRequest(@Size(max = 2000) String notes, Map<Long, Integer> used,
			@Size(max = 10) List<@NotBlank @Size(max = 100) String> stillToReturn) {

		public OutcomeRequest(String notes, Map<Long, Integer> used) {
			this(notes, used, null);
		}

		public List<String> pending() {
			return stillToReturn == null ? List.of()
					: stillToReturn.stream().map(String::strip).filter(item -> !item.isEmpty()).distinct().toList();
		}

	}

	/** One thing to bring, as sent by the task form. */
	public record SupplyLine(@NotBlank @Size(max = 100) String name, @Min(1) @Max(99) int quantity) {
	}

	/**
	 * A task as an admin enters it. Date and start time are campus time ("2026-10-21", "09:30"), so the
	 * browser's own time zone never matters. The employee's details are all optional. supplies are typed
	 * freely (things to bring); items reserve stock from the inventory (optional). parentTaskId marks a
	 * follow-up deployment for backordered items. autoAssign false keeps a new task unassigned (to leave it
	 * open, or because the admin is about to give it to someone in particular).
	 */
	public record TaskRequest(
			@NotNull TaskType type,
			@NotBlank @Size(max = 200) String title,
			@Size(max = 2000) String description,
			@NotNull LocalDate date,
			@NotNull @JsonFormat(pattern = "HH:mm") LocalTime startTime,
			@Min(5) @Max(600) int durationMinutes,
			@NotBlank @Size(max = 200) String location,
			@Size(max = 200) String employeeName,
			@Email @Size(max = 255) String employeeEmail,
			@Size(max = 50) String employeePhone,
			@NotNull @Size(max = 30) List<@Valid SupplyLine> supplies,
			@NotNull @Size(max = 20) List<@Valid PlannedLine> items,
			Long parentTaskId,
			Boolean autoAssign) {

		/** New tasks go to the least busy student on shift unless the admin says not to (autoAssign false). */
		public boolean assignAutomatically() {
			return autoAssign == null || autoAssign;
		}

	}

	/** One thing still out, with the task it belongs to. */
	public record PendingReturnResponse(Long id, String item, Long taskId, String taskTitle, LocalDate date, String location,
			String employeeName, String doneBy, Instant since) {

		public static PendingReturnResponse from(PendingReturn pending, Clock clock) {
			Task task = pending.getTask();
			return new PendingReturnResponse(pending.getId(), pending.getItem(), task.getId(), task.getTitle(),
					task.date(clock.getZone()), task.getLocation(), task.getEmployeeName(),
					task.getAssignee() == null ? null : TaskWorkflow.name(task.getAssignee()), pending.getCreatedAt());
		}
	}

	/** Who's looking, and what they may do. */
	public record TeamAccess(Long studentId, String name, TaskAccess access) {
	}

	/** An offer, with the task it's for and whether the student would be free then. */
	public record OfferResponse(Long id, Long taskId, String taskTitle, LocalDate date,
			@JsonFormat(pattern = "HH:mm") LocalTime startTime, @JsonFormat(pattern = "HH:mm") LocalTime endTime,
			String currentAssignee, Long studentId, String studentName, String note, TaskOffer.Status status,
			Instant createdAt, boolean available, String availabilityNote) {
	}

	/** What "I can do this" did: took the task straight away (it had nobody), or sent an offer to the admins. */
	public record OfferResult(boolean claimed, TaskResponse task, OfferResponse offer) {
	}

}
