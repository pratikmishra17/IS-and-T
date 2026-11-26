package com.isandt.backend.dto;

import java.time.Instant;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.isandt.backend.entity.Account.AccountStatus;
import com.isandt.backend.entity.Account.AfterLogin;
import com.isandt.backend.entity.Account.Role;
import com.isandt.backend.entity.Account;
import com.isandt.backend.entity.Student.TaskAccess;
import com.isandt.backend.entity.Student;

/**
 * Request and response shapes for user accounts: what the endpoints read from JSON and send back.
 */
public final class UserDtos {

	private UserDtos() {
	}

	/**
	 * What the API sends about a student or an admin; studentId and taskAccess are null for admins. It deliberately
	 * has no passwordHash: entities never leave the backend, only this record does. passwordSet tells
	 * admins whether someone has finished setting up their account. lockedUntil is only filled in on the
	 * admin's student list: when a login lock ends, or null if there's none.
	 */
	public record AccountResponse(Long id, String email, String firstName, String lastName, Role role, String studentId,
			AccountStatus status, boolean passwordSet, Instant createdAt, TaskAccess taskAccess, AfterLogin afterLogin,
			Instant lockedUntil) {

		public static AccountResponse from(Account account) {
			String studentId = account instanceof Student student ? student.getStudentId() : null;
			TaskAccess taskAccess = account instanceof Student student ? student.getTaskAccess() : null;
			return new AccountResponse(account.getId(), account.getEmail(), account.getFirstName(), account.getLastName(),
					account.getRole(), studentId, account.getStatus(), account.getPasswordHash() != null,
					account.getCreatedAt(), taskAccess, account.getAfterLogin(), null);
		}

		/** The same, saying until when the account's login is locked (too many wrong passwords), if it is. */
		public AccountResponse withLock(Instant until) {
			return new AccountResponse(id, email, firstName, lastName, role, studentId, status, passwordSet, createdAt, taskAccess,
					afterLogin, until);
		}

	}

	/** An admin's details, as an admin types them when adding or editing. */
	public record AdminDetails(
			@NotBlank @Size(max = 100) String firstName,
			@NotBlank @Size(max = 100) String lastName,
			@NotBlank @Email @Size(max = 255) String email) {
	}

	/** Body of PUT /api/account/after-login: {"afterLogin": "HOME" | "LAST_PAGE"}. */
	public record AfterLoginRequest(@NotNull AfterLogin afterLogin) {
	}

	/** Changing your own password: the current one proves it's really you at the keyboard. */
	public record ChangePasswordRequest(
			@NotBlank String currentPassword,
			@NotBlank @Size(min = 8, max = 72, message = "must be between 8 and 72 characters") String newPassword) {
	}

	/** Changing your own name on the My account page. */
	public record NameRequest(@NotBlank @Size(max = 100) String firstName, @NotBlank @Size(max = 100) String lastName) {
	}

	/** A student's details, as an admin types them when adding or editing. The student ID is required. */
	public record StudentDetails(
			@NotBlank @Size(max = 100) String firstName,
			@NotBlank @Size(max = 100) String lastName,
			@NotBlank @Email @Size(max = 255) String email,
			@NotBlank @Size(max = 50) String studentId) {
	}

	public record TaskAccessRequest(@NotNull TaskAccess access) {
	}

}
