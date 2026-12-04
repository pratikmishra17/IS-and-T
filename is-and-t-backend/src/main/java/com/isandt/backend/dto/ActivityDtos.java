package com.isandt.backend.dto;

import java.time.Instant;
import java.util.List;

import com.isandt.backend.entity.ActivityEntry;

/**
 * Request and response shapes for the activity log: what the endpoints read from JSON and send back.
 */
public final class ActivityDtos {

	private ActivityDtos() {
	}

	/** One page of the activity log, newest first; more = there's an older page. */
	public record ActivityPage(List<ActivityResponse> items, boolean more, long total) {
	}

	/**
	 * One entry, as the admin portal shows it. who is null when nobody was logged in (a failed login,
	 * say); role is "ADMIN", "STUDENT" or null.
	 */
	public record ActivityResponse(Long id, Instant at, String who, String email, String role, String action, String target,
			boolean succeeded, int status, String reason, String method, String path, String ipAddress) {

		public static ActivityResponse from(ActivityEntry entry) {
			return new ActivityResponse(entry.getId(), entry.getOccurredAt(), entry.getActorName(), entry.getActorEmail(),
					entry.getActorRole(), entry.getAction(), entry.getTarget(), entry.succeeded(), entry.getStatus(),
					entry.getReason(), entry.getHttpMethod(), entry.getPath(), entry.getIpAddress());
		}

	}

}
