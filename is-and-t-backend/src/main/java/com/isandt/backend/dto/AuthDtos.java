package com.isandt.backend.dto;

import java.time.Instant;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.isandt.backend.dto.UserDtos.AccountResponse;
import com.isandt.backend.entity.Account.Role;

/**
 * Request and response shapes for signing in and passwords: what the endpoints read from JSON and send back.
 */
public final class AuthDtos {

	private AuthDtos() {
	}

	public record ForgotPasswordRequest(@NotBlank @Email String email) {
	}

	/** A set-password or reset link's token, to check it or ask for a new link. */
	public record LinkRequest(@NotBlank @Size(max = 200) String token) {
	}

	/**
	 * A login attempt. {@code portal} is the portal the person is logging in to: students may only
	 * log in to the student portal (STUDENT) and admins only to the admin portal (ADMIN).
	 */
	public record LoginRequest(@NotBlank String email, @NotBlank String password, @NotNull Role portal) {
	}

	/**
	 * Who is logged in, plus what the browser needs to manage the session: when it times out if idle,
	 * when it ends regardless, and whether a new password must be chosen before anything else.
	 */
	public record SessionResponse(AccountResponse user, long idleTimeoutSeconds, Instant expiresAt,
			boolean mustChangePassword) {
	}

	/** BCrypt only uses the first 72 bytes of a password, so longer ones are refused. */
	public record SetPasswordRequest(
			@NotBlank String token,
			@NotBlank @Size(min = 8, max = 72, message = "must be between 8 and 72 characters") String password) {
	}

	/** After setting a password: whose account it was, so the app can open the right portal's login page. */
	public record SetPasswordResponse(Role role) {
	}

}
