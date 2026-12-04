package com.isandt.backend.controller;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.Saved;
import com.isandt.backend.dto.TimeOffDtos.ReviewBody;
import com.isandt.backend.dto.TimeOffDtos.TimeOffBody;
import com.isandt.backend.dto.TimeOffDtos.TimeOffResponse;
import com.isandt.backend.service.TimeOffServices.TimeOffService;

/**
 * Time off. Students use /api/me/time-off (their own requests); admins use /api/admin/time-off.
 * SecurityConfig decides who may call which, by the /api/me and /api/admin prefixes.
 */
@RestController
public class TimeOffController {

	private final TimeOffService service;

	public TimeOffController(TimeOffService service) {
		this.service = service;
	}

	@Activity("Asked for time off")
	@PostMapping("/api/me/time-off")
	@ResponseStatus(HttpStatus.CREATED)
	public TimeOffResponse request(@Valid @RequestBody TimeOffBody body, @AuthenticationPrincipal AuthenticatedUser me) {
		return service.request(me.getId(), body);
	}

	@GetMapping("/api/me/time-off")
	public List<TimeOffResponse> mine(@AuthenticationPrincipal AuthenticatedUser me) {
		return service.mine(me.getId());
	}

	@Activity("Withdrew a time-off request")
	@PostMapping("/api/me/time-off/{id}/withdraw")
	public TimeOffResponse withdraw(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser me) {
		return service.withdraw(id, me.getId());
	}

	@GetMapping("/api/admin/time-off")
	public List<TimeOffResponse> pending() {
		return service.pending();
	}

	@GetMapping("/api/admin/time-off/count")
	public Map<String, Long> pendingCount() {
		return Map.of("pending", service.pendingCount());
	}

	@Activity("Approved time off")
	@PostMapping("/api/admin/time-off/{id}/approve")
	public Saved<TimeOffResponse> approve(@PathVariable Long id, @Valid @RequestBody(required = false) ReviewBody body,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return service.approve(id, admin.getId(), body);
	}

	@Activity("Declined time off")
	@PostMapping("/api/admin/time-off/{id}/decline")
	public TimeOffResponse decline(@PathVariable Long id, @Valid @RequestBody(required = false) ReviewBody body,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return service.decline(id, admin.getId(), body);
	}

}
