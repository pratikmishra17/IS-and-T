package com.isandt.backend.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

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

import com.isandt.backend.dto.ScheduleDtos.ExceptionRequest;
import com.isandt.backend.util.Utils.Dates;

/** A one-off change for one date: a day off (CANCEL), an extra shift (EXTRA) or time off for part of it (OFF). */
@Entity
@Table(name = "shift_exceptions")
public class ShiftException {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "student_id")
	private Student student;

	@Column(name = "shift_date", nullable = false)
	private LocalDate date;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ShiftExceptionType type;

	@Column(name = "start_time")
	private LocalTime start;

	@Column(name = "end_time")
	private LocalTime end;

	private String reason;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "created_by_id")
	private Admin createdBy;

	@Column(nullable = false)
	private Instant createdAt;

	protected ShiftException() {
	}

	public ShiftException(Student student, ExceptionRequest request, Admin createdBy, Instant createdAt) {
		this.student = student;
		this.date = request.date();
		this.type = request.type();
		boolean timed = request.type() != ShiftExceptionType.CANCEL;
		this.start = timed ? request.start() : null;
		this.end = timed ? request.end() : null;
		this.reason = request.reason() == null || request.reason().isBlank() ? null : request.reason().trim();
		this.createdBy = createdBy;
		this.createdAt = createdAt;
	}

	public Long getId() {
		return id;
	}

	/** "Sam Lee, 2026-10-20", for the activity log. */
	public String describe() {
		return student.getFirstName() + " " + student.getLastName() + ", " + Dates.day(date);
	}

	public Long studentId() {
		return student.getId();
	}

	public LocalDate getDate() {
		return date;
	}

	public ShiftExceptionType getType() {
		return type;
	}

	public LocalTime getStart() {
		return start;
	}

	public LocalTime getEnd() {
		return end;
	}

	public String getReason() {
		return reason;
	}

	public enum ShiftExceptionType {
		/** No shifts on this date (sick day, exam day). */
		CANCEL,
		/** An added shift on this date. */
		EXTRA,
		/** Time off for part of this date (with times): shifts that day are cut around it. */
		OFF
	}

}
