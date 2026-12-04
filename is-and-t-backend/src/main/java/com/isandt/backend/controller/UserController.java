package com.isandt.backend.controller;

import java.util.List;

import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.config.SecurityConfig.SessionGuardFilter;
import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.UserDtos.AccountResponse;
import com.isandt.backend.dto.UserDtos.AdminDetails;
import com.isandt.backend.dto.UserDtos.AfterLoginRequest;
import com.isandt.backend.dto.UserDtos.ChangePasswordRequest;
import com.isandt.backend.dto.UserDtos.NameRequest;
import com.isandt.backend.dto.UserDtos.StudentDetails;
import com.isandt.backend.dto.UserDtos.TaskAccessRequest;
import com.isandt.backend.service.UserServices.AdminService;
import com.isandt.backend.service.UserServices.MyAccountService;
import com.isandt.backend.service.UserServices.StudentService;

/**
 * User accounts: admins manage students and other admins; everyone manages their own account.
 */
@RestController
public class UserController {

	private final StudentService studentService;

	private final AdminService adminService;

	private final MyAccountService myAccountService;

	public UserController(StudentService studentService, AdminService adminService, MyAccountService myAccountService) {
		this.studentService = studentService;
		this.adminService = adminService;
		this.myAccountService = myAccountService;
	}

	// ---- Admin: students (/api/admin/students) ----

	@GetMapping("/api/admin/students")
	public List<AccountResponse> listStudents() {
		return studentService.list();
	}

	@Activity("Added a student")
	@PostMapping("/api/admin/students")
	@ResponseStatus(HttpStatus.CREATED)
	public AccountResponse createStudent(@Valid @RequestBody StudentDetails details,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return studentService.create(details, admin.getId());
	}

	@Activity("Changed a student's details")
	@PutMapping("/api/admin/students/{id}")
	public AccountResponse updateStudent(@PathVariable Long id, @Valid @RequestBody StudentDetails details) {
		return studentService.update(id, details);
	}

	/** Emails a set-password link again (for example, the first one expired). */
	@Activity("Sent a student a set-password link")
	@PostMapping("/api/admin/students/{id}/send-password-link")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void sendStudentPasswordLink(@PathVariable Long id) {
		studentService.sendPasswordLink(id);
	}

	/** Body: {"access": "VIEW" | "COMPLETE" | "EDIT"} */
	@Activity("Changed what a student may do with tasks")
	@PutMapping("/api/admin/students/{id}/task-access")
	public AccountResponse changeTaskAccess(@PathVariable Long id, @Valid @RequestBody TaskAccessRequest request) {
		return studentService.changeTaskAccess(id, request.access());
	}

	/** Lets a student who tried too many wrong passwords log in again straight away. */
	@Activity("Unlocked a student's login")
	@PostMapping("/api/admin/students/{id}/unlock")
	public AccountResponse unlockStudent(@PathVariable Long id) {
		return studentService.unlock(id);
	}

	@Activity("Turned a student account back on")
	@PostMapping("/api/admin/students/{id}/enable")
	public AccountResponse enableStudent(@PathVariable Long id) {
		return studentService.enable(id);
	}

	@Activity("Turned off a student account")
	@PostMapping("/api/admin/students/{id}/disable")
	public AccountResponse disableStudent(@PathVariable Long id) {
		return studentService.disable(id);
	}

	@Activity("Deleted a student")
	@DeleteMapping("/api/admin/students/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void removeStudent(@PathVariable Long id) {
		studentService.remove(id);
	}

	// ---- Admin: admins (/api/admin/admins) ----

	@GetMapping("/api/admin/admins")
	public List<AccountResponse> listAdmins() {
		return adminService.list();
	}

	@Activity("Added an admin")
	@PostMapping("/api/admin/admins")
	@ResponseStatus(HttpStatus.CREATED)
	public AccountResponse createAdmin(@Valid @RequestBody AdminDetails details,
			@AuthenticationPrincipal AuthenticatedUser admin) {
		return adminService.create(details, admin.getId());
	}

	@Activity("Changed an admin's details")
	@PutMapping("/api/admin/admins/{id}")
	public AccountResponse updateAdmin(@PathVariable Long id, @Valid @RequestBody AdminDetails details) {
		return adminService.update(id, details);
	}

	/** Emails a set-password link again (for example, the first one expired). */
	@Activity("Sent an admin a set-password link")
	@PostMapping("/api/admin/admins/{id}/send-password-link")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void sendAdminPasswordLink(@PathVariable Long id) {
		adminService.sendPasswordLink(id);
	}

	@Activity("Turned an admin account back on")
	@PostMapping("/api/admin/admins/{id}/enable")
	public AccountResponse enableAdmin(@PathVariable Long id) {
		return adminService.enable(id);
	}

	@Activity("Turned off an admin account")
	@PostMapping("/api/admin/admins/{id}/disable")
	public AccountResponse disableAdmin(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser admin) {
		return adminService.disable(id, admin.getId());
	}

	@Activity("Deleted an admin")
	@DeleteMapping("/api/admin/admins/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void removeAdmin(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser admin) {
		adminService.remove(id, admin.getId());
	}

	// ---- My account (/api/account) ----

	@Activity("Changed their name")
	@PutMapping("/api/account/name")
	public AccountResponse rename(@Valid @RequestBody NameRequest request, @AuthenticationPrincipal AuthenticatedUser me) {
		return myAccountService.rename(me.getRole(), me.getId(), request);
	}

	@Activity("Chose what opens after logging in")
	@PutMapping("/api/account/after-login")
	public AccountResponse chooseAfterLogin(@Valid @RequestBody AfterLoginRequest request, @AuthenticationPrincipal AuthenticatedUser me) {
		return myAccountService.chooseAfterLogin(me.getRole(), me.getId(), request);
	}

	/** Your other sessions are signed out; this one is kept by moving it to the new session version. */
	@Activity("Changed their password")
	@PostMapping("/api/account/password")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void changePassword(@Valid @RequestBody ChangePasswordRequest request,
			@AuthenticationPrincipal AuthenticatedUser me, HttpSession session) {
		int version = myAccountService.changePassword(me.getRole(), me.getId(), request);
		session.setAttribute(SessionGuardFilter.VERSION, version);
	}

}
