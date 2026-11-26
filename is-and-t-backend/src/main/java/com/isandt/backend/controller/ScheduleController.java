package com.isandt.backend.controller;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.CalendarDtos.SemesterResponse;
import com.isandt.backend.dto.Saved;
import com.isandt.backend.dto.ScheduleDtos.AvailabilityRequest;
import com.isandt.backend.dto.ScheduleDtos.ChangeRequest;
import com.isandt.backend.dto.ScheduleDtos.ChangeResponse;
import com.isandt.backend.dto.ScheduleDtos.ExceptionInfo;
import com.isandt.backend.dto.ScheduleDtos.ExceptionRequest;
import com.isandt.backend.dto.ScheduleDtos.PendingRequest;
import com.isandt.backend.dto.ScheduleDtos.Review;
import com.isandt.backend.dto.ScheduleDtos.SemesterUsage;
import com.isandt.backend.dto.ScheduleDtos.ShiftsRequest;
import com.isandt.backend.dto.ScheduleDtos.StudentSchedule;
import com.isandt.backend.dto.ScheduleDtos.Week;
import com.isandt.backend.service.ScheduleServices.AdminScheduleService;
import com.isandt.backend.service.ScheduleServices.ShiftChangeService;
import com.isandt.backend.service.ScheduleServices.StudentScheduleService;

/**
 * Schedules and shifts: hours students submit, shifts admins set, and shift change requests.
 * Admin endpoints are under /api/admin/schedule, a student's own under /api/me/schedule.
 */
@RestController
public class ScheduleController {

	private final AdminScheduleService adminScheduleService;

	private final StudentScheduleService studentScheduleService;

	private final ShiftChangeService shiftChangeService;

	public ScheduleController(AdminScheduleService adminScheduleService, StudentScheduleService studentScheduleService,
			ShiftChangeService shiftChangeService) {
		this.adminScheduleService = adminScheduleService;
		this.studentScheduleService = studentScheduleService;
		this.shiftChangeService = shiftChangeService;
	}

	// ---- Admin: schedules and shifts (/api/admin/schedule) ----

	@GetMapping("/api/admin/schedule/requests")
	public List<PendingRequest> pendingRequests() {
		return adminScheduleService.pendingRequests();
	}

	/** GET /semesters/5/usage: what deleting that semester would also delete. */
	@GetMapping("/api/admin/schedule/semesters/{semesterId}/usage")
	public SemesterUsage semesterUsage(@PathVariable Long semesterId) {
		return adminScheduleService.semesterUsage(semesterId);
	}

	@GetMapping("/api/admin/schedule/students/{studentId}")
	public StudentSchedule studentSchedule(@PathVariable Long studentId, @RequestParam Long semesterId) {
		return adminScheduleService.studentSchedule(studentId, semesterId);
	}

	@Activity("Set a student's weekly shifts")
	@PutMapping("/api/admin/schedule/students/{studentId}/shifts")
	public Saved<StudentSchedule> setShifts(@PathVariable Long studentId, @RequestParam Long semesterId,
			@Valid @RequestBody ShiftsRequest request, @AuthenticationPrincipal AuthenticatedUser admin) {
		return adminScheduleService.setShifts(studentId, semesterId, request, admin.getId());
	}

	@Activity("Changed a student's shifts for one day")
	@PostMapping("/api/admin/schedule/students/{studentId}/exceptions")
	public Saved<ExceptionInfo> addException(@PathVariable Long studentId, @Valid @RequestBody ExceptionRequest request,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return adminScheduleService.addException(studentId, request, admin.getId());
	}

	@Activity("Removed a one-day shift change")
	@DeleteMapping("/api/admin/schedule/exceptions/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteException(@PathVariable Long id) {
		adminScheduleService.deleteException(id);
	}

	/** GET /week?start=2026-10-19 (any day of that week); without start, this week. */
	@GetMapping("/api/admin/schedule/week")
	public Week week(@RequestParam(required = false) LocalDate start) {
		return adminScheduleService.week(start);
	}

	// ---- Student: my schedule (/api/me/schedule) ----

	@GetMapping("/api/me/schedule/semesters")
	public List<SemesterResponse> semesters() {
		return studentScheduleService.semesters();
	}

	@GetMapping("/api/me/schedule")
	public StudentSchedule get(@RequestParam Long semesterId, @AuthenticationPrincipal AuthenticatedUser me) {
		return studentScheduleService.get(me.getId(), semesterId);
	}

	@Activity("Saved their class times and preferred hours")
	@PutMapping("/api/me/schedule/availability")
	public StudentSchedule saveAvailability(@RequestParam Long semesterId, @Valid @RequestBody AvailabilityRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return studentScheduleService.saveAvailability(me.getId(), semesterId, request);
	}

	@Activity("Sent their preferred hours for approval")
	@PostMapping("/api/me/schedule/submit")
	public StudentSchedule submit(@RequestParam Long semesterId, @AuthenticationPrincipal AuthenticatedUser me) {
		return studentScheduleService.submit(me.getId(), semesterId);
	}

	// ---- Shift change requests ----

	/*
	 * Shift change requests. Students (/api/me/…) ask and can withdraw; admins (/api/admin/…) approve
	 * or decline. Who may call which is decided by the path, in SecurityConfig.
	 */

	@GetMapping("/api/me/schedule/changes")
	public List<ChangeResponse> mine(@AuthenticationPrincipal AuthenticatedUser me) {
		return shiftChangeService.mine(me.getId());
	}

	@Activity("Asked to change their shifts")
	@PostMapping("/api/me/schedule/changes")
	@ResponseStatus(HttpStatus.CREATED)
	public ChangeResponse request(@Valid @RequestBody ChangeRequest request, @AuthenticationPrincipal AuthenticatedUser me) {
		return shiftChangeService.request(me.getId(), request);
	}

	@Activity("Withdrew a shift change request")
	@PostMapping("/api/me/schedule/changes/{id}/withdraw")
	public ChangeResponse withdraw(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return shiftChangeService.withdraw(id, me.getId());
	}

	@GetMapping("/api/admin/schedule/changes")
	public List<ChangeResponse> pending() {
		return shiftChangeService.pending();
	}

	@Activity("Approved a shift change")
	@PostMapping("/api/admin/schedule/changes/{id}/approve")
	public ChangeResponse approve(@PathVariable Long id, @Valid @RequestBody(required = false) Review review,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return shiftChangeService.approve(id, admin.getId(), review == null ? null : review.note());
	}

	@Activity("Declined a shift change")
	@PostMapping("/api/admin/schedule/changes/{id}/decline")
	public ChangeResponse decline(@PathVariable Long id, @Valid @RequestBody(required = false) Review review,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return shiftChangeService.decline(id, admin.getId(), review == null ? null : review.note());
	}

}
