package com.isandt.backend.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** A student asking for their preferred hours to be approved as shifts for a semester. */
@Entity
@Table(name = "schedule_requests")
public class ScheduleRequest {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "student_id")
	private Student student;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "semester_id")
	private Semester semester;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ScheduleRequestStatus status;

	@Column(nullable = false)
	private Instant submittedAt;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "reviewed_by_id")
	private Admin reviewedBy;

	private Instant reviewedAt;

	protected ScheduleRequest() {
	}

	public ScheduleRequest(Student student, Semester semester, Instant submittedAt) {
		this.student = student;
		this.semester = semester;
		this.status = ScheduleRequestStatus.SUBMITTED;
		this.submittedAt = submittedAt;
	}

	/** Submitting again while still waiting just moves the request's time forward. */
	public void resubmit(Instant submittedAt) {
		this.submittedAt = submittedAt;
	}

	public void approve(Admin admin, boolean changed, Instant reviewedAt) {
		this.status = changed ? ScheduleRequestStatus.APPROVED_WITH_CHANGES : ScheduleRequestStatus.APPROVED;
		this.reviewedBy = admin;
		this.reviewedAt = reviewedAt;
	}

	public Long getId() {
		return id;
	}

	public Student getStudent() {
		return student;
	}

	public Semester getSemester() {
		return semester;
	}

	public ScheduleRequestStatus getStatus() {
		return status;
	}

	public Instant getSubmittedAt() {
		return submittedAt;
	}

	public Instant getReviewedAt() {
		return reviewedAt;
	}

	public enum ScheduleRequestStatus {
		/** Waiting for an admin. */
		SUBMITTED,
		/** Approved exactly as the student asked. */
		APPROVED,
		/** Approved after the admin changed the hours. */
		APPROVED_WITH_CHANGES
	}

}
