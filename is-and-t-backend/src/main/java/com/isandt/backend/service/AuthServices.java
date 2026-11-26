package com.isandt.backend.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.dto.AuthDtos.ForgotPasswordRequest;
import com.isandt.backend.dto.AuthDtos.SetPasswordRequest;
import com.isandt.backend.entity.Account.Role;
import com.isandt.backend.entity.Account;
import com.isandt.backend.entity.PasswordToken.TokenPurpose;
import com.isandt.backend.entity.PasswordToken;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.exception.ApiExceptionHandler.TooManyAttemptsException;
import com.isandt.backend.repo.Repositories.PasswordTokenRepository;
import com.isandt.backend.service.UserServices.AccountEmails;
import com.isandt.backend.service.UserServices.Accounts;

/**
 * Signing in.
 * <ul>
 * <li>AuthService: login, logout and password links.</li>
 * <li>PasswordTokenService: the single-use tokens in password emails.</li>
 * <li>LoginThrottle: limits on repeated attempts, and locked accounts.</li>
 * <li>SessionPolicy: how long a session lasts.</li>
 * </ul>
 */
public final class AuthServices {

	private AuthServices() {
	}

	/**
	 * What anyone can do without being logged in: set a password from an email link, and ask for
	 * a password reset. There is no self-registration; admins add every account.
	 */
	@Service
	public static class AuthService {

		private final Accounts accounts;

		private final PasswordTokenService passwordTokens;

		private final PasswordEncoder passwordEncoder;

		private final AccountEmails emails;

		public AuthService(Accounts accounts, PasswordTokenService passwordTokens, PasswordEncoder passwordEncoder,
				AccountEmails emails) {
			this.accounts = accounts;
			this.passwordTokens = passwordTokens;
			this.passwordEncoder = passwordEncoder;
			this.emails = emails;
		}

		@Transactional
		public Role setPassword(SetPasswordRequest request) {
			Account account = passwordTokens.redeem(request.token());
			ActivityLog.actingAs(account); // the log names them, not whoever is logged in on this browser
			if (!account.isActive()) {
				throw new ConflictException("This account is not active.");
			}
			account.changePasswordHash(passwordEncoder.encode(request.password()));
			return account.getRole();
		}

		/**
		 * "Send me a new one" from a used or expired link: a fresh link goes to that account's own email
		 * (set-password if they never set one, otherwise reset). Nothing happens for a working or unknown
		 * link, or a disabled account; the caller always gets the same answer either way.
		 */
		@Transactional
		public void renewLink(String rawToken) {
			passwordTokens.accountForRenewal(rawToken).filter(Account::isActive)
					.ifPresent(account -> Accounts.sendPasswordLink(account, passwordTokens, emails));
		}

		/**
		 * Sends a reset link only if an admin has added this email, as a student or an admin (and the
		 * account isn't disabled). This also covers someone whose first "you've been added" link
		 * expired. It always succeeds from the caller's point of view, so it can't be used to find out
		 * who has an account.
		 */
		@Transactional
		public void requestPasswordReset(ForgotPasswordRequest request) {
			accounts.findByEmail(request.email())
					.filter(Account::isActive)
					.ifPresent(account -> emails.passwordReset(account,
							passwordTokens.issue(account, TokenPurpose.RESET_PASSWORD)));
		}

	}

	/**
	 * Issues and redeems the single-use tokens in set-password and reset-password links.
	 * The raw token only ever exists in the email; the database stores its SHA-256 hash,
	 * so someone who reads the database can't use the links.
	 */
	@Service
	public static class PasswordTokenService {

		private static final Duration SET_PASSWORD_VALIDITY = Duration.ofHours(48);

		private static final Duration RESET_PASSWORD_VALIDITY = Duration.ofHours(1);

		private final SecureRandom random = new SecureRandom();

		private final PasswordTokenRepository tokens;

		private final Clock clock;

		public PasswordTokenService(PasswordTokenRepository tokens, Clock clock) {
			this.tokens = tokens;
			this.clock = clock;
		}

		/** Creates a token for the account and returns the raw value to put in the email link. */
		@Transactional
		public String issue(Account account, TokenPurpose purpose) {
			byte[] bytes = new byte[32];
			random.nextBytes(bytes);
			String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

			Duration validity = purpose == TokenPurpose.SET_PASSWORD ? SET_PASSWORD_VALIDITY : RESET_PASSWORD_VALIDITY;
			Instant now = Instant.now(clock);
			tokens.save(new PasswordToken(account, hash(rawToken), purpose, now, now.plus(validity)));
			return rawToken;
		}

		/**
		 * Uses up the token and returns its account. Every other unused link for that account stops
		 * working too, so an older email can't be used after the password has been set.
		 */
		@Transactional
		public Account redeem(String rawToken) {
			PasswordToken token = tokens.findByTokenHash(hash(rawToken))
					.filter(candidate -> candidate.isUsable(Instant.now(clock)))
					.orElseThrow(() -> new ConflictException("This link is invalid or has expired."));

			Account account = token.getAccount();
			tokens.findUnusedFor(account).forEach(PasswordToken::markUsed);
			return account;
		}

		/** What a link's token is now, so the set-password page can say so before anyone types a password. */
		public enum LinkState {
			VALID, USED, EXPIRED, INVALID
		}

		@Transactional(readOnly = true)
		public LinkState check(String rawToken) {
			return tokens.findByTokenHash(hash(rawToken))
					.map(token -> token.isUsable(Instant.now(clock)) ? LinkState.VALID : token.isUsed() ? LinkState.USED : LinkState.EXPIRED)
					.orElse(LinkState.INVALID);
		}

		/** The account behind a used or expired link ("send me a new one"); empty for a working or unknown link. */
		@Transactional(readOnly = true)
		public Optional<Account> accountForRenewal(String rawToken) {
			return tokens.findByTokenHash(hash(rawToken)).filter(token -> !token.isUsable(Instant.now(clock))).map(PasswordToken::getAccount);
		}

		public static String hash(String rawToken) {
			try {
				byte[] digest = MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.UTF_8));
				return HexFormat.of().formatHex(digest);
			}
			catch (NoSuchAlgorithmException ex) {
				throw new IllegalStateException("SHA-256 is always available in Java", ex);
			}
		}

	}

	/**
	 * Slows down password guessing: remembers recent attempts per key ("login:email:sam@...",
	 * "login:ip:10.0.0.5") and refuses more once a limit is reached within a time window.
	 * <p>
	 * Kept in memory, so a restart forgets it; fine for one server. With several servers it would move to
	 * the database or a cache shared between them.
	 */
	@Component
	public static class LoginThrottle {

		/** One limit: at most {@code max} attempts per {@code window}. */
		public record Limit(String name, int max, Duration window) {
		}

		public static final Limit LOGIN_PER_ACCOUNT = new Limit("login:email", 5, Duration.ofMinutes(15));

		public static final Limit LOGIN_PER_ADDRESS = new Limit("login:ip", 20, Duration.ofMinutes(15));

		public static final Limit RESET_PER_ACCOUNT = new Limit("reset:email", 3, Duration.ofHours(1));

		public static final Limit RESET_PER_ADDRESS = new Limit("reset:ip", 5, Duration.ofMinutes(15));

		public static final Limit SET_PASSWORD_PER_ADDRESS = new Limit("set-password:ip", 10, Duration.ofMinutes(15));

		private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

		private final Clock clock;

		public LoginThrottle(Clock clock) {
			this.clock = clock;
		}

		/** Throws if the limit is already reached for this value (an email or an address). */
		public void check(Limit limit, String value) {
			Deque<Instant> recent = recent(limit, value);
			synchronized (recent) {
				if (recent.size() >= limit.max()) {
					long secondsLeft = Duration.between(Instant.now(clock), recent.peekFirst().plus(limit.window())).toSeconds();
					long minutes = Math.max(1, (secondsLeft + 59) / 60); // rounded up: "1 minute" until it's over
					throw new TooManyAttemptsException("Too many attempts. Please wait " + minutes + " minute"
							+ (minutes == 1 ? "" : "s") + " and try again.");
				}
			}
		}

		public void record(Limit limit, String value) {
			Deque<Instant> recent = recent(limit, value);
			synchronized (recent) {
				recent.addLast(Instant.now(clock));
			}
		}

		/** When this key's limit stops refusing attempts, or empty if it isn't refusing them now. */
		public Optional<Instant> lockedUntil(Limit limit, String value) {
			Deque<Instant> recent = recent(limit, value);
			synchronized (recent) {
				return recent.size() >= limit.max() ? Optional.of(recent.peekFirst().plus(limit.window())) : Optional.empty();
			}
		}

		public void reset(Limit limit, String value) {
			attempts.remove(limit.name() + ":" + value);
		}

		/** The attempts for this key still inside the window (older ones are dropped). */
		private Deque<Instant> recent(Limit limit, String value) {
			Deque<Instant> recent = attempts.computeIfAbsent(limit.name() + ":" + value, key -> new ArrayDeque<>());
			Instant cutoff = Instant.now(clock).minus(limit.window());
			synchronized (recent) {
				while (!recent.isEmpty() && recent.peekFirst().isBefore(cutoff)) {
					recent.pollFirst();
				}
			}
			return recent;
		}

		/**
		 * When an account can try again: the later of its login and reset locks, or empty if it isn't
		 * locked. Shown to admins on the Users page.
		 */
		public Optional<Instant> accountLockedUntil(String email) {
			String key = Account.normalizeEmail(email);
			Optional<Instant> login = lockedUntil(LOGIN_PER_ACCOUNT, key);
			Optional<Instant> reset = lockedUntil(RESET_PER_ACCOUNT, key);
			return login.isEmpty() ? reset : reset.filter(r -> r.isAfter(login.get())).or(() -> login);
		}

		/** An admin lifts both of the account's locks now (the per-network-address limits are not the account's). */
		public void unlockAccount(String email) {
			String key = Account.normalizeEmail(email);
			reset(LOGIN_PER_ACCOUNT, key);
			reset(RESET_PER_ACCOUNT, key);
		}

	}

	/** How long a login lasts: an idle timeout per role, and a maximum length however active you are. */
	@Component
	public static class SessionPolicy {

		private final Duration adminIdle;

		private final Duration studentIdle;

		private final Duration maxLength;

		public SessionPolicy(@Value("${app.session.admin-idle-minutes}") int adminIdleMinutes,
				@Value("${app.session.student-idle-minutes}") int studentIdleMinutes,
				@Value("${app.session.max-hours}") int maxHours) {
			this.adminIdle = Duration.ofMinutes(adminIdleMinutes);
			this.studentIdle = Duration.ofMinutes(studentIdleMinutes);
			this.maxLength = Duration.ofHours(maxHours);
		}

		/** Admins can do more damage, so their sessions time out sooner. */
		public Duration idleTimeout(Role role) {
			return role == Role.ADMIN ? adminIdle : studentIdle;
		}

		public Duration maxLength() {
			return maxLength;
		}

	}

}
