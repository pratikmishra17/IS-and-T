package com.isandt.backend.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.dto.UserDtos.AccountResponse;
import com.isandt.backend.dto.UserDtos.AdminDetails;
import com.isandt.backend.dto.UserDtos.AfterLoginRequest;
import com.isandt.backend.dto.UserDtos.ChangePasswordRequest;
import com.isandt.backend.dto.UserDtos.NameRequest;
import com.isandt.backend.dto.UserDtos.StudentDetails;
import com.isandt.backend.entity.Account.Role;
import com.isandt.backend.entity.Account;
import com.isandt.backend.entity.Admin;
import com.isandt.backend.entity.PasswordToken.TokenPurpose;
import com.isandt.backend.entity.Student.TaskAccess;
import com.isandt.backend.entity.Student;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.exception.ApiExceptionHandler.NotFoundException;
import com.isandt.backend.repo.Repositories.AdminRepository;
import com.isandt.backend.repo.Repositories.StudentRepository;
import com.isandt.backend.service.AuthServices.LoginThrottle;
import com.isandt.backend.service.AuthServices.PasswordTokenService;
import com.isandt.backend.service.EmailSender.EmailMessage;
import com.isandt.backend.service.Events.StudentUnavailable;

/**
 * Everything about user accounts.
 * <ul>
 * <li>StudentService / AdminService: admins add, edit, disable and remove accounts.</li>
 * <li>MyAccountService: anyone changes their own name, password and start page.</li>
 * <li>Accounts: finding an account by email across students and admins.</li>
 * <li>AppUserDetailsService: how Spring Security loads an account at login.</li>
 * <li>AccountEmails: welcome and password emails.</li>
 * </ul>
 */
public final class UserServices {

	private UserServices() {
	}

	/** What admins do with student accounts in the admin portal. */
	@Service
	public static class StudentService {

		private final StudentRepository students;

		private final AdminRepository admins;

		private final Accounts accounts;

		private final PasswordTokenService passwordTokens;

		private final AccountEmails emails;

		private final ApplicationEventPublisher events;

		private final LoginThrottle loginThrottle;

		public StudentService(StudentRepository students, AdminRepository admins, Accounts accounts,
				PasswordTokenService passwordTokens, AccountEmails emails, ApplicationEventPublisher events, LoginThrottle loginThrottle) {
			this.loginThrottle = loginThrottle;
			this.students = students;
			this.admins = admins;
			this.accounts = accounts;
			this.passwordTokens = passwordTokens;
			this.emails = emails;
			this.events = events;
		}

		@Transactional(readOnly = true)
		public List<AccountResponse> list() {
			return students.findAllByOrderByLastNameAscFirstNameAsc().stream()
					.map(student -> AccountResponse.from(student).withLock(loginThrottle.accountLockedUntil(student.getEmail()).orElse(null)))
					.toList();
		}

		/** Lifts a login lock (too many wrong passwords or reset requests) before it runs out. */
		@Transactional(readOnly = true)
		public AccountResponse unlock(Long id) {
			Student student = students.findById(id).orElseThrow(() -> new NotFoundException("Student not found."));
			ActivityLog.about(student.getFirstName() + " " + student.getLastName());
			loginThrottle.unlockAccount(student.getEmail());
			return AccountResponse.from(student);
		}

		/** Adds a student and emails them a link to set their password. */
		@Transactional
		public AccountResponse create(StudentDetails details, Long adminId) {
			accounts.requireEmailFree(details.email());
			requireStudentIdFree(details.studentId());

			Admin addedBy = admins.findById(adminId).orElseThrow(() -> new NotFoundException("Admin not found."));
			Student student = students.save(
					new Student(details.email(), details.firstName(), details.lastName(), details.studentId(), addedBy));
			emails.added(student, passwordTokens.issue(student, TokenPurpose.SET_PASSWORD));
			return AccountResponse.from(student);
		}

		/**
		 * Changes name, email and student ID. No save() call is needed: the student was loaded inside
		 * this transaction, so Hibernate notices the changes and writes them when it commits.
		 */
		@Transactional
		public AccountResponse update(Long id, StudentDetails details) {
			Student student = find(id);
			accounts.requireEmailFree(details.email(), student);
			if (!student.getStudentId().equals(details.studentId().trim())) {
				requireStudentIdFree(details.studentId());
			}
			student.rename(details.firstName(), details.lastName());
			student.changeEmail(details.email());
			student.changeStudentId(details.studentId());
			return AccountResponse.from(student);
		}

		@Transactional
		public void sendPasswordLink(Long id) {
			Student student = find(id);
			ActivityLog.about(student.getFirstName() + " " + student.getLastName());
			Accounts.sendPasswordLink(student, passwordTokens, emails);
		}

		/** What the student may do with the team's tasks (see TaskAccess). */
		@Transactional
		public AccountResponse changeTaskAccess(Long id, TaskAccess access) {
			Student student = find(id);
			student.changeTaskAccess(access);
			return AccountResponse.from(student);
		}

		@Transactional
		public AccountResponse disable(Long id) {
			Student student = find(id);
			if (!student.isActive()) {
				throw new ConflictException("This account is already disabled.");
			}
			student.disable();
			events.publishEvent(new StudentUnavailable(id, student.getFirstName() + "'s account was disabled"));
			return AccountResponse.from(student);
		}

		@Transactional
		public AccountResponse enable(Long id) {
			Student student = find(id);
			student.enable();
			return AccountResponse.from(student);
		}

		/** Deletes the account for good. Their unused password links go with it (ON DELETE CASCADE). */
		@Transactional
		public void remove(Long id) {
			Student student = find(id);
			ActivityLog.about(student.getFirstName() + " " + student.getLastName()); // gone after this, so named now
			events.publishEvent(new StudentUnavailable(id, student.getFirstName() + " was removed"));
			students.deleteNow(id);
		}

		private void requireStudentIdFree(String studentId) {
			if (students.existsByStudentId(studentId.trim())) {
				throw new ConflictException("A student with this student ID already exists.");
			}
		}

		private Student find(Long id) {
			return students.findById(id).orElseThrow(() -> new NotFoundException("Student " + id + " not found."));
		}

	}

	/**
	 * What admins do with other admin accounts. No admin can disable or remove themselves, which also
	 * guarantees there is always at least one active admin left.
	 */
	@Service
	public static class AdminService {

		private final AdminRepository admins;

		private final Accounts accounts;

		private final PasswordTokenService passwordTokens;

		private final AccountEmails emails;

		public AdminService(AdminRepository admins, Accounts accounts, PasswordTokenService passwordTokens,
				AccountEmails emails) {
			this.admins = admins;
			this.accounts = accounts;
			this.passwordTokens = passwordTokens;
			this.emails = emails;
		}

		@Transactional(readOnly = true)
		public List<AccountResponse> list() {
			return admins.findAllByOrderByLastNameAscFirstNameAsc().stream().map(AccountResponse::from).toList();
		}

		/** Adds an admin and emails them a link to set their password. */
		@Transactional
		public AccountResponse create(AdminDetails details, Long currentAdminId) {
			accounts.requireEmailFree(details.email());

			Admin admin = admins.save(
					new Admin(details.email(), details.firstName(), details.lastName(), find(currentAdminId)));
			emails.added(admin, passwordTokens.issue(admin, TokenPurpose.SET_PASSWORD));
			return AccountResponse.from(admin);
		}

		@Transactional
		public AccountResponse update(Long id, AdminDetails details) {
			Admin admin = find(id);
			accounts.requireEmailFree(details.email(), admin);
			admin.rename(details.firstName(), details.lastName());
			admin.changeEmail(details.email());
			return AccountResponse.from(admin);
		}

		@Transactional
		public void sendPasswordLink(Long id) {
			Admin admin = find(id);
			ActivityLog.about(admin.getFirstName() + " " + admin.getLastName());
			Accounts.sendPasswordLink(admin, passwordTokens, emails);
		}

		@Transactional
		public AccountResponse disable(Long id, Long currentAdminId) {
			Admin admin = findOther(id, currentAdminId);
			if (!admin.isActive()) {
				throw new ConflictException("This account is already disabled.");
			}
			admin.disable();
			return AccountResponse.from(admin);
		}

		@Transactional
		public AccountResponse enable(Long id) {
			Admin admin = find(id);
			admin.enable();
			return AccountResponse.from(admin);
		}

		/**
		 * Deletes the admin for good. Anyone they added keeps their account; "added by" just becomes
		 * empty (ON DELETE SET NULL in the database).
		 */
		@Transactional
		public void remove(Long id, Long currentAdminId) {
			Admin admin = findOther(id, currentAdminId);
			ActivityLog.about(admin.getFirstName() + " " + admin.getLastName()); // gone after this, so named now
			admins.delete(admin);
		}

		private Admin find(Long id) {
			return admins.findById(id).orElseThrow(() -> new NotFoundException("Admin " + id + " not found."));
		}

		private Admin findOther(Long id, Long currentAdminId) {
			if (id.equals(currentAdminId)) {
				throw new ConflictException("You can't disable or remove your own account.");
			}
			return find(id);
		}

	}

	/** What anyone logged in (student or admin) can change about their own account. */
	@Service
	public static class MyAccountService {

		private final Accounts accounts;

		private final PasswordEncoder passwordEncoder;

		public MyAccountService(Accounts accounts, PasswordEncoder passwordEncoder) {
			this.accounts = accounts;
			this.passwordEncoder = passwordEncoder;
		}

		@Transactional
		public AccountResponse rename(Role role, Long id, NameRequest request) {
			Account account = accounts.find(role, id);
			account.rename(request.firstName(), request.lastName());
			return AccountResponse.from(account);
		}

		@Transactional
		public AccountResponse chooseAfterLogin(Role role, Long id, AfterLoginRequest request) {
			Account account = accounts.find(role, id);
			account.chooseAfterLogin(request.afterLogin());
			return AccountResponse.from(account);
		}

		/**
		 * Requires the current password, so someone who finds a logged-in laptop can't lock the owner
		 * out. passwordEncoder.matches() hashes the typed password the same way and compares. Every other
		 * session of the account is signed out; returns the new session version for the current one.
		 */
		@Transactional
		public int changePassword(Role role, Long id, ChangePasswordRequest request) {
			Account account = accounts.find(role, id);
			if (!passwordEncoder.matches(request.currentPassword(), account.getPasswordHash())) {
				throw new ConflictException("Your current password is incorrect.");
			}
			if (passwordEncoder.matches(request.newPassword(), account.getPasswordHash())) {
				throw new ConflictException("Choose a password different from your current one.");
			}
			account.changePasswordHash(passwordEncoder.encode(request.newPassword()));
			return account.getSessionVersion();
		}

	}

	/**
	 * Questions that span both tables: "who has this email?" for login and password resets, and
	 * "is this email free?" when adding someone. PostgreSQL can keep an email unique within one table,
	 * but not across two, so that rule is checked here before every insert.
	 */
	@Service
	public static class Accounts {

		private final AdminRepository admins;

		private final StudentRepository students;

		public Accounts(AdminRepository admins, StudentRepository students) {
			this.admins = admins;
			this.students = students;
		}

		@Transactional(readOnly = true)
		public Optional<Account> findByEmail(String email) {
			String normalized = Account.normalizeEmail(email);
			return admins.findByEmail(normalized).map(Account.class::cast)
					.or(() -> students.findByEmail(normalized).map(Account.class::cast));
		}

		/** Throws if a student or an admin already uses this email. */
		public void requireEmailFree(String email) {
			String normalized = Account.normalizeEmail(email);
			if (admins.existsByEmail(normalized) || students.existsByEmail(normalized)) {
				throw new ConflictException("An account with this email already exists.");
			}
		}

		/** Same, when editing: keeping your own current email is fine. */
		public void requireEmailFree(String email, Account owner) {
			if (!owner.getEmail().equals(Account.normalizeEmail(email))) {
				requireEmailFree(email);
			}
		}

		/** What the session check needs about an account, read fresh on every request. */
		public record SessionState(boolean active, int sessionVersion, boolean mustChangePassword) {
		}

		@Transactional(readOnly = true)
		public Optional<SessionState> sessionState(Role role, Long id) {
			Optional<? extends Account> account = role == Role.ADMIN ? admins.findById(id) : students.findById(id);
			return account.map(a -> new SessionState(a.isActive(), a.getSessionVersion(), a.isMustChangePassword()));
		}

		/** The logged-in person, from the role and id stored in their session. */
		@Transactional(readOnly = true)
		public AccountResponse describe(Role role, Long id) {
			return AccountResponse.from(find(role, id));
		}

		public Account find(Role role, Long id) {
			Optional<? extends Account> account = role == Role.ADMIN ? admins.findById(id) : students.findById(id);
			return account.orElseThrow(() -> new NotFoundException("Account not found."));
		}

		/**
		 * Emails a set-password link: the "you've been added" email if they never set a password,
		 * otherwise a reset email. Used by the admin portal's "Send set-password link".
		 */
		public static void sendPasswordLink(Account account, PasswordTokenService tokens, AccountEmails emails) {
			if (!account.isActive()) {
				throw new ConflictException("Enable this account before sending a link.");
			}
			if (account.getPasswordHash() == null) {
				emails.added(account, tokens.issue(account, TokenPurpose.SET_PASSWORD));
			}
			else {
				emails.passwordReset(account, tokens.issue(account, TokenPurpose.RESET_PASSWORD));
			}
		}

	}

	/**
	 * How Spring Security looks up the email typed at login, in the admins table and then the
	 * students table. Spring then compares the typed password against the stored hash itself.
	 */
	@Service
	public static class AppUserDetailsService implements UserDetailsService {

		private final Accounts accounts;

		public AppUserDetailsService(Accounts accounts) {
			this.accounts = accounts;
		}

		@Override
		public UserDetails loadUserByUsername(String email) {
			return accounts.findByEmail(email)
					.filter(account -> account.getPasswordHash() != null)
					.map(AuthenticatedUser::new)
					.orElseThrow(() -> new UsernameNotFoundException("No account with a password for this email"));
		}

	}

	/**
	 * The wording of every account-related email, kept in one place so the services
	 * only decide when to send them.
	 */
	@Component
	public static class AccountEmails {

		private final EmailSender sender;

		private final String frontendUrl;

		public AccountEmails(EmailSender sender, @Value("${app.frontend-url}") String frontendUrl) {
			this.sender = sender;
			this.frontendUrl = frontendUrl;
		}

		/** Sent when an admin adds a student or another admin. */
		public void added(Account account, String token) {
			String portal = account.getRole() == Role.ADMIN ? "IS&T admin portal" : "IS&T portal";
			sender.send(new EmailMessage(account.getEmail(), "You've been added to the " + portal, """
					Hi %s,

					You've been added to the %s. Set your password to get started:
					%s

					This link works once and expires in 48 hours. After setting your password you'll be
					taken to the login page; bookmark it for next time.""".formatted(account.getFirstName(), portal,
					setPasswordLink(token))));
		}

		public void passwordReset(Account account, String token) {
			sender.send(new EmailMessage(account.getEmail(), "Set a new IS&T password", """
					Hi %s,

					Use this link to choose a new password:
					%s

					This link works once and expires in 1 hour. If you didn't ask for this, ignore this email."""
					.formatted(account.getFirstName(), setPasswordLink(token))));
		}

		private String setPasswordLink(String token) {
			return frontendUrl + "/set-password?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);
		}

	}

}
