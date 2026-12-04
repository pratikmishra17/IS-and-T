package com.isandt.backend.dto;

import java.time.LocalTime;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * Request and response shapes for settings: what the endpoints read from JSON and send back.
 */
public final class SettingsDtos {

	private SettingsDtos() {
	}

	public record SettingsRequest(
			@NotNull @JsonFormat(pattern = "HH:mm") LocalTime digestTime,
			@Min(5) @Max(600) int defaultTaskDuration,
			@NotNull List<Long> digestRecipientIds) {
	}

	public record SettingsResponse(@JsonFormat(pattern = "HH:mm") LocalTime digestTime, int defaultTaskDuration,
			List<Recipient> admins) {

		/** An admin, and whether they get the daily digest. */
		public record Recipient(Long id, String name, String email, boolean active, boolean receivesDigest) {
		}

	}

}
