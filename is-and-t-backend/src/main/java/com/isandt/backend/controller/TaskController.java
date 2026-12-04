package com.isandt.backend.controller;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import jakarta.validation.Valid;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
import com.isandt.backend.dto.Saved;
import com.isandt.backend.dto.TaskDtos.AssignRequest;
import com.isandt.backend.dto.TaskDtos.Backorder;
import com.isandt.backend.dto.TaskDtos.Candidate;
import com.isandt.backend.dto.TaskDtos.HandOffRequest;
import com.isandt.backend.dto.TaskDtos.MyTasks;
import com.isandt.backend.dto.TaskDtos.OfferResponse;
import com.isandt.backend.dto.TaskDtos.OutcomeRequest;
import com.isandt.backend.dto.TaskDtos.PendingReturnResponse;
import com.isandt.backend.dto.TaskDtos.Person;
import com.isandt.backend.dto.TaskDtos.TaskDetail;
import com.isandt.backend.dto.TaskDtos.TaskRequest;
import com.isandt.backend.dto.TaskDtos.TaskResponse;
import com.isandt.backend.entity.Task.TaskStatus;
import com.isandt.backend.service.TaskServices.AdminTaskService;
import com.isandt.backend.service.TaskServices.PendingReturnService;
import com.isandt.backend.service.TaskServices.StudentTaskService;
import com.isandt.backend.service.TaskServices.TeamTaskService;

/**
 * Tasks: admins plan, assign and follow up on tasks and answer offers; students see and finish their own.
 * The team view students share lives in TeamController.
 */
@RestController
public class TaskController {

	private final AdminTaskService adminTaskService;

	private final PendingReturnService pendingReturnService;

	private final TeamTaskService teamTaskService;

	private final StudentTaskService studentTaskService;

	public TaskController(AdminTaskService adminTaskService, PendingReturnService pendingReturnService,
			TeamTaskService teamTaskService, StudentTaskService studentTaskService) {
		this.adminTaskService = adminTaskService;
		this.pendingReturnService = pendingReturnService;
		this.teamTaskService = teamTaskService;
		this.studentTaskService = studentTaskService;
	}

	// ---- Admin: tasks (/api/admin/tasks) ----

	/** Things finished tasks are still waiting to get back (an old laptop, an old PC...). */
	@GetMapping("/api/admin/tasks/pending-returns")
	public List<PendingReturnResponse> pendingReturns() {
		return pendingReturnService.outstanding();
	}

	@Activity("Marked an item as returned")
	@PostMapping("/api/admin/tasks/pending-returns/{id}/returned")
	public PendingReturnResponse markReturned(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser admin) {
		return pendingReturnService.markReturned(id, admin.getId());
	}

	/** GET /api/admin/tasks?from=2026-10-19&to=2026-10-23[&status=UNASSIGNED] */
	@GetMapping("/api/admin/tasks")
	public List<TaskResponse> list(@RequestParam LocalDate from, @RequestParam LocalDate to,
			@RequestParam(required = false) TaskStatus status) {
		return adminTaskService.list(from, to, status);
	}

	@GetMapping("/api/admin/tasks/{id}")
	public TaskDetail detail(@PathVariable Long id) {
		return adminTaskService.detail(id);
	}

	@Activity("Created a task")
	@PostMapping("/api/admin/tasks")
	@ResponseStatus(HttpStatus.CREATED)
	public Saved<TaskResponse> create(@Valid @RequestBody TaskRequest request, @AuthenticationPrincipal AuthenticatedUser admin) {
		return adminTaskService.create(request, admin.getId());
	}

	@Activity("Changed a task")
	@PutMapping("/api/admin/tasks/{id}")
	public Saved<TaskResponse> update(@PathVariable Long id, @Valid @RequestBody TaskRequest request,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return adminTaskService.update(id, request, admin.getId());
	}

	@Activity("Cancelled a task")
	@PostMapping("/api/admin/tasks/{id}/cancel")
	public TaskResponse cancel(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser admin) {
		return adminTaskService.cancel(id, admin.getId());
	}

	/** GET /api/admin/tasks/availability?date=2026-10-27&start=10:00&minutes=30: who'd be free then, for a new task. */
	@GetMapping("/api/admin/tasks/availability")
	public List<Candidate> availability(@RequestParam LocalDate date, @RequestParam @DateTimeFormat(pattern = "HH:mm") LocalTime start,
			@RequestParam int minutes, @RequestParam(required = false) Long ignoreTaskId) {
		return adminTaskService.availability(date, start, Math.max(5, Math.min(600, minutes)), ignoreTaskId);
	}

	@GetMapping("/api/admin/tasks/{id}/candidates")
	public List<Candidate> candidates(@PathVariable Long id) {
		return adminTaskService.candidates(id);
	}

	@Activity("Assigned a task")
	@PostMapping("/api/admin/tasks/{id}/assign")
	public Saved<TaskResponse> assign(@PathVariable Long id, @RequestBody AssignRequest request,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return adminTaskService.assign(id, request, admin.getId());
	}

	@GetMapping("/api/admin/tasks/backorders")
	public List<Backorder> backorders() {
		return adminTaskService.backorders();
	}

	// ---- Admin: offers to take a task (/api/admin/task-offers) ----

	@GetMapping("/api/admin/task-offers")
	public List<OfferResponse> pending() {
		return teamTaskService.pendingOffers();
	}

	@Activity("Accepted an offer to take a task")
	@PostMapping("/api/admin/task-offers/{id}/accept")
	public OfferResponse accept(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser admin) {
		return teamTaskService.accept(id, admin.getId());
	}

	@Activity("Declined an offer to take a task")
	@PostMapping("/api/admin/task-offers/{id}/decline")
	public OfferResponse decline(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser admin) {
		return teamTaskService.decline(id, admin.getId());
	}

	// ---- Student: my tasks (/api/me/tasks) ----

	@GetMapping("/api/me/tasks")
	public MyTasks myTasks(@AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.myTasks(me.getId());
	}

	@Activity("Claimed a task")
	@PostMapping("/api/me/tasks/{id}/claim")
	public TaskResponse claim(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.claim(id, me.getId());
	}

	@Activity("Gave a task back")
	@PostMapping("/api/me/tasks/{id}/opt-out")
	public TaskResponse optOut(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.optOut(id, me.getId());
	}

	@GetMapping("/api/me/tasks/{id}/colleagues")
	public List<Person> colleagues(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.colleagues(id, me.getId());
	}

	@Activity("Handed a task to someone else")
	@PostMapping("/api/me/tasks/{id}/hand-off")
	public TaskResponse handOff(@PathVariable Long id, @Valid @RequestBody HandOffRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.handOff(id, me.getId(), request);
	}

	@Activity("Marked a task done")
	@PostMapping("/api/me/tasks/{id}/complete")
	public TaskResponse complete(@PathVariable Long id, @Valid @RequestBody OutcomeRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.complete(id, me.getId(), request);
	}

	@Activity("Marked a task as couldn't be done")
	@PostMapping("/api/me/tasks/{id}/not-completed")
	public TaskResponse notCompleted(@PathVariable Long id, @Valid @RequestBody OutcomeRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return studentTaskService.notCompleted(id, me.getId(), request);
	}

}
