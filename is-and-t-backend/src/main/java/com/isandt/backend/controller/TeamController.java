package com.isandt.backend.controller;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.InventoryDtos.ItemResponse;
import com.isandt.backend.dto.InventoryDtos.LocationResponse;
import com.isandt.backend.dto.Saved;
import com.isandt.backend.dto.ScheduleDtos.Week;
import com.isandt.backend.dto.TaskDtos.AssignRequest;
import com.isandt.backend.dto.TaskDtos.Candidate;
import com.isandt.backend.dto.TaskDtos.OfferResponse;
import com.isandt.backend.dto.TaskDtos.OfferResult;
import com.isandt.backend.dto.TaskDtos.OutcomeRequest;
import com.isandt.backend.dto.TaskDtos.TaskDetail;
import com.isandt.backend.dto.TaskDtos.TaskRequest;
import com.isandt.backend.dto.TaskDtos.TaskResponse;
import com.isandt.backend.dto.TaskDtos.TeamAccess;
import com.isandt.backend.entity.Student.TaskAccess;
import com.isandt.backend.service.InventoryServices.CatalogService;
import com.isandt.backend.service.InventoryServices.ItemService;
import com.isandt.backend.service.ScheduleServices.AdminScheduleService;
import com.isandt.backend.service.SettingsServices.SettingsService;
import com.isandt.backend.service.TaskServices.TeamTaskService;

/**
 * Student portal: the Team page (/api/me/team, students only). Everyone's shifts and tasks for any
 * week or the semester; the rest depends on the student's access (TeamTaskService checks it).
 */
@RestController
@RequestMapping("/api/me/team")
public class TeamController {

	private final TeamTaskService team;

	private final AdminScheduleService schedule;

	private final ItemService items;

	private final CatalogService catalog;

	private final SettingsService settings;

	public TeamController(TeamTaskService team, AdminScheduleService schedule, ItemService items, CatalogService catalog,
			SettingsService settings) {
		this.team = team;
		this.schedule = schedule;
		this.items = items;
		this.catalog = catalog;
		this.settings = settings;
	}

	public record OfferRequest(@Size(max = 500) String note) {
	}

	@GetMapping("/access")
	public TeamAccess access(@AuthenticationPrincipal AuthenticatedUser me) {
		return team.access(me.getId());
	}

	/** Everyone's shifts, Monday to Sunday of the week containing date (this week if none). */
	@GetMapping("/week")
	public Week week(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		return schedule.week(date);
	}

	@GetMapping("/tasks")
	public List<TaskResponse> tasks(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return team.list(from, to);
	}

	@GetMapping("/tasks/{id}")
	public TaskDetail task(@PathVariable Long id) {
		return team.detail(id);
	}

	// ---- I can do this ----

	@Activity("Offered to take a task")
	@PostMapping("/tasks/{id}/offer")
	public OfferResult offer(@PathVariable Long id, @Valid @RequestBody(required = false) OfferRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return team.offer(id, me.getId(), request == null ? null : request.note());
	}

	@GetMapping("/offers")
	public List<OfferResponse> myOffers(@AuthenticationPrincipal AuthenticatedUser me) {
		return team.myOffers(me.getId());
	}

	@Activity("Withdrew an offer to take a task")
	@PostMapping("/offers/{id}/withdraw")
	public OfferResponse withdrawOffer(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return team.withdrawOffer(id, me.getId());
	}

	// ---- Marking done (complete access, or their own task) ----

	@Activity("Marked a task done")
	@PostMapping("/tasks/{id}/complete")
	public TaskResponse complete(@PathVariable Long id, @Valid @RequestBody OutcomeRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return team.complete(id, me.getId(), request);
	}

	@Activity("Marked a task as couldn't be done")
	@PostMapping("/tasks/{id}/not-completed")
	public TaskResponse notCompleted(@PathVariable Long id, @Valid @RequestBody OutcomeRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return team.notCompleted(id, me.getId(), request);
	}

	// ---- Planning (edit access): the same requests as the admin Planner's ----

	@Activity("Created a task")
	@PostMapping("/tasks")
	@ResponseStatus(HttpStatus.CREATED)
	public Saved<TaskResponse> create(@Valid @RequestBody TaskRequest request, @AuthenticationPrincipal AuthenticatedUser me) {
		return team.create(request, me.getId());
	}

	@Activity("Changed a task")
	@PutMapping("/tasks/{id}")
	public Saved<TaskResponse> update(@PathVariable Long id, @Valid @RequestBody TaskRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return team.update(id, request, me.getId());
	}

	@Activity("Cancelled a task")
	@PostMapping("/tasks/{id}/cancel")
	public TaskResponse cancel(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return team.cancel(id, me.getId());
	}

	@Activity("Assigned a task")
	@PostMapping("/tasks/{id}/assign")
	public Saved<TaskResponse> assign(@PathVariable Long id, @RequestBody AssignRequest request,
			@AuthenticationPrincipal AuthenticatedUser me) {
		return team.assign(id, request, me.getId());
	}

	@GetMapping("/tasks/{id}/candidates")
	public List<Candidate> candidates(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return team.candidates(id, me.getId());
	}

	@GetMapping("/tasks/availability")
	public List<Candidate> availability(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
			@RequestParam @DateTimeFormat(pattern = "HH:mm") LocalTime start, @RequestParam int minutes,
			@RequestParam(required = false) Long ignoreTaskId, @AuthenticationPrincipal AuthenticatedUser me) {
		return team.availability(date, start, minutes, ignoreTaskId, me.getId());
	}

	/** What the task form needs: items and where they're kept (edit access only). */
	@GetMapping("/items")
	public List<ItemResponse> items(@AuthenticationPrincipal AuthenticatedUser me) {
		team.require(me.getId(), TaskAccess.EDIT);
		return items.list();
	}

	@GetMapping("/locations")
	public List<LocationResponse> locations(@AuthenticationPrincipal AuthenticatedUser me) {
		team.require(me.getId(), TaskAccess.EDIT);
		return catalog.locations();
	}

	/** The task form's default length, from the admin settings. */
	@GetMapping("/task-defaults")
	public Map<String, Integer> taskDefaults() {
		return Map.of("defaultTaskDuration", settings.get().defaultTaskDuration());
	}

}
