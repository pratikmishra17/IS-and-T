package com.isandt.backend.entity;

import java.time.DayOfWeek;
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

import com.isandt.backend.dto.ScheduleDtos.TimeBlock;

/** An approved weekly shift: this student works Monday 09:00–13:00 every week of this semester. */
@Entity
@Table(name = "shift_patterns")
public class ShiftPattern {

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
	@Column(name = "day_of_week", nullable = false)
	private DayOfWeek day;

	@Column(name = "start_time", nullable = false)
	private LocalTime start;

	@Column(name = "end_time", nullable = false)
	private LocalTime end;

	protected ShiftPattern() {
	}

	public ShiftPattern(Student student, Semester semester, TimeBlock block) {
		this.student = student;
		this.semester = semester;
		this.day = block.day();
		this.start = block.start();
		this.end = block.end();
	}

	public Long studentId() {
		return student.getId();
	}

	public Long semesterId() {
		return semester.getId();
	}

	public TimeBlock toBlock() {
		return new TimeBlock(day, start, end);
	}

}
