package com.isandt.backend.entity;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.BatchSize;

import com.isandt.backend.dto.TaskDtos.TaskRequest;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;

/** A deployment or fix for an employee, at a time and place, done by one student. */
@Entity
@Table(name = "tasks")
public class Task {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private TaskType type;

	@Column(nullable = false)
	private String title;

	private String description;

	/** An exact moment (stored with its time zone); shown in campus time. */
	@Column(nullable = false)
	private Instant startAt;

	@Column(nullable = false)
	private int durationMinutes;

	/** Where it happens, typed freely ("BU 201", "Rhodes Tower 1408"). */
	@Column(nullable = false)
	private String location;

	private String employeeName;

	private String employeeEmail;

	private String employeePhone;

	/**
	 * What to bring, in the order the admin typed it. @ElementCollection stores the list in its own
	 * table (task_supplies) owned by this task; @OrderColumn keeps the order. @BatchSize loads the
	 * lists of many tasks in a few queries instead of one per task.
	 */
	@ElementCollection
	@CollectionTable(name = "task_supplies", joinColumns = @JoinColumn(name = "task_id"))
	@OrderColumn(name = "position")
	@BatchSize(size = 50)
	private List<Supply> supplies = new ArrayList<>();

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private TaskStatus status;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "assignee_id")
	private Student assignee;

	private boolean claimedOffShift;

	private String outcomeNotes;

	private Instant finishedAt;

	@Column(name = "parent_task_id")
	private Long parentTaskId;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "created_by_id")
	private Admin createdBy;

	@Column(nullable = false)
	private Instant createdAt;

	/**
	 * Optimistic locking: Hibernate adds "WHERE version = ?" to every UPDATE and increments it. If two
	 * students claim the same task at once, the second UPDATE matches no row and fails instead of
	 * silently overwriting the first claim.
	 */
	@Version
	private int version;

	protected Task() {
	}

	public Task(TaskRequest request, ZoneId zone, Admin createdBy) {
		this.status = TaskStatus.UNASSIGNED;
		this.createdBy = createdBy;
		this.createdAt = Instant.now();
		this.parentTaskId = request.parentTaskId();
		update(request, zone);
	}

	public void update(TaskRequest request, ZoneId zone) {
		this.type = request.type();
		this.title = request.title().trim();
		this.description = blankToNull(request.description());
		this.startAt = request.date().atTime(request.startTime()).atZone(zone).toInstant();
		this.durationMinutes = request.durationMinutes();
		this.location = request.location().trim();
		this.employeeName = blankToNull(request.employeeName());
		this.employeeEmail = blankToNull(request.employeeEmail());
		this.employeePhone = blankToNull(request.employeePhone());
		this.supplies.clear();
		request.supplies().forEach(line -> this.supplies.add(new Supply(line.name().trim(), line.quantity())));
	}

	public void assignTo(Student student, boolean offShift) {
		requireOpen();
		this.status = TaskStatus.ASSIGNED;
		this.assignee = student;
		this.claimedOffShift = offShift;
	}

	public void unassign() {
		requireOpen();
		this.status = TaskStatus.UNASSIGNED;
		this.assignee = null;
		this.claimedOffShift = false;
	}

	public void complete(String notes) {
		finish(TaskStatus.COMPLETED, notes);
	}

	public void notCompleted(String notes) {
		finish(TaskStatus.NOT_COMPLETED, notes);
	}

	public void cancel() {
		requireOpen();
		this.status = TaskStatus.CANCELLED;
		this.finishedAt = Instant.now();
	}

	private void finish(TaskStatus outcome, String notes) {
		if (status != TaskStatus.ASSIGNED) {
			throw new ConflictException("Only an assigned task can be finished.");
		}
		this.status = outcome;
		this.outcomeNotes = blankToNull(notes);
		this.finishedAt = Instant.now();
	}

	public void requireOpen() {
		if (!status.isOpen()) {
			throw new ConflictException("This task is " + status.name().toLowerCase().replace('_', ' ') + ", so it can't be changed.");
		}
	}

	public Instant endAt() {
		return startAt.plus(Duration.ofMinutes(durationMinutes));
	}

	/**
	 * Shares at least one minute with the other task. The other task is read through its getter, not
	 * its field: it may be a Hibernate stand-in (a lazy proxy, e.g. the task of an offer), whose fields
	 * stay empty until a method loads it.
	 */
	public boolean overlaps(Task other) {
		return startAt.isBefore(other.endAt()) && other.getStartAt().isBefore(endAt());
	}

	public LocalDate date(ZoneId zone) {
		return startAt.atZone(zone).toLocalDate();
	}

	public LocalTime startTime(ZoneId zone) {
		return startAt.atZone(zone).toLocalTime();
	}

	public LocalTime endTime(ZoneId zone) {
		return endAt().atZone(zone).toLocalTime();
	}

	/** Tasks can't run past midnight (shifts don't). */
	public boolean endsSameDay(ZoneId zone) {
		return endAt().atZone(zone).toLocalDate().equals(date(zone)) || endTime(zone).equals(LocalTime.MIDNIGHT);
	}

	private static String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	public Long getId() {
		return id;
	}

	public TaskType getType() {
		return type;
	}

	public String getTitle() {
		return title;
	}

	public String getDescription() {
		return description;
	}

	public Instant getStartAt() {
		return startAt;
	}

	public int getDurationMinutes() {
		return durationMinutes;
	}

	public String getLocation() {
		return location;
	}

	public String getEmployeeName() {
		return employeeName;
	}

	public String getEmployeeEmail() {
		return employeeEmail;
	}

	public String getEmployeePhone() {
		return employeePhone;
	}

	public List<Supply> getSupplies() {
		return supplies;
	}

	public TaskStatus getStatus() {
		return status;
	}

	public Student getAssignee() {
		return assignee;
	}

	public boolean isClaimedOffShift() {
		return claimedOffShift;
	}

	public String getOutcomeNotes() {
		return outcomeNotes;
	}

	public Instant getFinishedAt() {
		return finishedAt;
	}

	/** Made by an admin; tasks students with edit access make have no admin on them. */
	public boolean isCreatedByAdmin() {
		return createdBy != null;
	}

	public Long getParentTaskId() {
		return parentTaskId;
	}

	public enum TaskStatus {
		UNASSIGNED, ASSIGNED, COMPLETED, NOT_COMPLETED, CANCELLED;

		/** Still to be done: it can be assigned, rescheduled or cancelled. */
		public boolean isOpen() {
			return this == UNASSIGNED || this == ASSIGNED;
		}
	}

	public enum TaskType {
		/** Setting up a full system (laptop/PC, monitors, keyboard, mouse, webcam) for an employee. */
		DEPLOYMENT,
		/** Fixing a problem for an employee. */
		FIX
	}

	/**
	 * Something a student should bring to a task, as typed by the admin ("Webcam", 1). Not linked to
	 * the inventory: for that, a task reserves stock (PlannedItem) instead.
	 * <p>
	 * An @Embeddable has no id or table of its own: it's stored as rows of task_supplies that belong
	 * to their task (see Task.supplies).
	 */
	@Embeddable
	public static class Supply {

		@Column(nullable = false)
		private String name;

		@Column(nullable = false)
		private int quantity;

		protected Supply() {
		}

		public Supply(String name, int quantity) {
			this.name = name;
			this.quantity = quantity;
		}

		public String getName() {
			return name;
		}

		public int getQuantity() {
			return quantity;
		}

	}

}
