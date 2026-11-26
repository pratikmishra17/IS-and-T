package com.isandt.backend.controller;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;

import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.SettingsDtos.SettingsRequest;
import com.isandt.backend.dto.SettingsDtos.SettingsResponse;
import com.isandt.backend.service.SettingsServices.DailyDigest;
import com.isandt.backend.service.SettingsServices.SettingsService;

/** Admin portal: settings. Admins only (/api/admin/**). */
@RestController
@RequestMapping("/api/admin/settings")
public class SettingsController {

	private final SettingsService settings;

	private final DailyDigest digest;

	private final Clock clock;

	public SettingsController(SettingsService settings, DailyDigest digest, Clock clock) {
		this.settings = settings;
		this.digest = digest;
		this.clock = clock;
	}

	@GetMapping
	public SettingsResponse get() {
		return settings.get();
	}

	@Activity("Changed the settings")
	@PutMapping
	public SettingsResponse update(@Valid @RequestBody SettingsRequest request) {
		return settings.update(request);
	}

	/** Sends today's digest right now, to check what it looks like. Doesn't affect the scheduled one. */
	@Activity("Sent the daily digest now")
	@PostMapping("/digest/send-now")
	public Map<String, Integer> sendDigestNow() {
		return Map.of("sentTo", digest.send(LocalDate.now(clock)));
	}

}
