package com.isandt.backend.config;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.filter.OncePerRequestFilter;

import com.isandt.backend.entity.Account.Role;
import com.isandt.backend.entity.Account;
import com.isandt.backend.service.ActivityLog;
import com.isandt.backend.service.AuthServices.SessionPolicy;
import com.isandt.backend.service.UserServices.Accounts;

@Configuration
public class SecurityConfig {

	/**
	 * Every request passes through this chain of filters before reaching a controller.
	 * Rules are checked top to bottom; the first match wins.
	 */
	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository securityContextRepository,
			Accounts accounts, SessionPolicy policy, Clock clock, ActivityLog activity,
			@Value("${app.security.secure-cookies:false}") boolean secureCookies) {
		// The CSRF cookie: readable by Angular (that's how it sends the token back), SameSite=Lax so other
		// sites' requests don't carry it, and Secure (HTTPS only) in production.
		CookieCsrfTokenRepository csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
		csrfTokens.setCookieCustomizer(cookie -> cookie.sameSite("Lax").secure(secureCookies));

		http
			.authorizeHttpRequests(auth -> auth
				.requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/set-password",
						"/api/auth/forgot-password", "/api/auth/password-link/check", "/api/auth/password-link/renew").permitAll()
				.requestMatchers(HttpMethod.GET, "/api/auth/me").permitAll()
				// Calendar apps fetch feeds without logging in; the secret token in the URL protects them.
				.requestMatchers(HttpMethod.GET, "/api/calendar/*").permitAll()
				.requestMatchers("/error").permitAll()
				.requestMatchers("/api/admin/**").hasRole("ADMIN")
				.requestMatchers("/api/me/**").hasRole("STUDENT")
				.anyRequest().authenticated())
			// The login session is kept in the HTTP session (a JSESSIONID cookie).
			.securityContext(context -> context.securityContextRepository(securityContextRepository))
			// CSRF protection for a single-page app: the server sets an XSRF-TOKEN cookie and Angular
			// sends it back in an X-XSRF-TOKEN header on every POST/PUT/DELETE.
			.csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokens))
			// Ends sessions that are too old, disabled or revoked, and enforces "choose a new password first".
			.addFilterAfter(new SessionGuardFilter(accounts, policy, clock), LogoutFilter.class)
			// Browser protections on every API response. The API only ever returns data, so it may load
			// nothing, run nothing and never be shown inside another page.
			.headers(headers -> headers
				.contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
				.frameOptions(frame -> frame.deny())
				.referrerPolicy(referrer -> referrer.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
				.addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", "camera=(), microphone=(), geolocation=()")))
			// Not logged in: answer 401 instead of redirecting to a login page the API doesn't have.
			.exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
			.logout(logout -> logout
				.logoutUrl("/api/auth/logout")
				// Logging out never reaches a controller, so it's written to the activity log here
				.addLogoutHandler((request, response, authentication) -> activity.loggedOut(request, authentication))
				.logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler()));
		return http.build();
	}

	/**
	 * Hashes passwords with BCrypt. The stored value is prefixed with "{bcrypt}", so a stronger
	 * algorithm can be introduced later without breaking existing passwords.
	 */
	@Bean
	public PasswordEncoder passwordEncoder() {
		return PasswordEncoderFactories.createDelegatingPasswordEncoder();
	}

	/** Checks an email and password: loads the user, then compares the password with its hash. */
	@Bean
	public AuthenticationManager authenticationManager(UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
		DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
		provider.setPasswordEncoder(passwordEncoder);
		return new ProviderManager(provider);
	}

	@Bean
	public SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	/**
	 * Checks every logged-in request against the database, so the server can end sessions:
	 * <ul>
	 * <li>older than the maximum length (12 hours by default), however active;</li>
	 * <li>for an account that has since been disabled or removed;</li>
	 * <li>revoked by a password change (the account's session version moved on).</li>
	 * </ul>
	 * An ended session is treated as logged out from that request on (the API answers 401). Accounts
	 * that must choose a new password may only do that, check who they are, or log out.
	 * <p>
	 * Not a Spring bean on purpose: SecurityConfig adds it to the security filter chain, in the right
	 * place; as a bean, Spring Boot would also run it a second time outside that chain.
	 */
	public static class SessionGuardFilter extends OncePerRequestFilter {

		public static final String LOGIN_AT = "isandt.loginAt";

		public static final String VERSION = "isandt.sessionVersion";

		private static final Set<String> ALLOWED_BEFORE_NEW_PASSWORD = Set.of("/api/auth/me", "/api/auth/logout",
				"/api/account/password");

		private final Accounts accounts;

		private final SessionPolicy policy;

		private final Clock clock;

		public SessionGuardFilter(Accounts accounts, SessionPolicy policy, Clock clock) {
			this.accounts = accounts;
			this.policy = policy;
			this.clock = clock;
		}

		@Override
		protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
				throws ServletException, IOException {
			HttpSession session = request.getSession(false);
			Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
			if (session != null && authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
				Optional<Accounts.SessionState> state = accounts.sessionState(user.getRole(), user.getId());
				if (!isValid(session, state)) {
					session.invalidate();
					SecurityContextHolder.clearContext();
				}
				else if (state.get().mustChangePassword() && !ALLOWED_BEFORE_NEW_PASSWORD.contains(request.getRequestURI())) {
					response.setStatus(HttpStatus.FORBIDDEN.value());
					response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
					response.getWriter().write("{\"status\":403,\"title\":\"Forbidden\",\"detail\":\"Choose a new password first.\"}");
					return;
				}
			}
			chain.doFilter(request, response);
		}

		private boolean isValid(HttpSession session, Optional<Accounts.SessionState> state) {
			Instant loginAt = (Instant) session.getAttribute(LOGIN_AT);
			Integer version = (Integer) session.getAttribute(VERSION);
			return loginAt != null && version != null
					&& loginAt.plus(policy.maxLength()).isAfter(Instant.now(clock))
					&& state.filter(s -> s.active() && s.sessionVersion() == version).isPresent();
		}

	}

	/**
	 * The logged-in person as Spring Security sees it, stored in the HTTP session after login.
	 * Controllers receive it with @AuthenticationPrincipal to know who is calling.
	 * <p>
	 * Students and admins are numbered separately (student 1 and admin 1 are different people),
	 * so an id only means something together with the role.
	 */
	public static class AuthenticatedUser implements UserDetails, CredentialsContainer {

		private final Long id;

		private final String email;

		private final Role role;

		private final boolean active;

		private String passwordHash;

		public AuthenticatedUser(Account account) {
			this.id = account.getId();
			this.email = account.getEmail();
			this.role = account.getRole();
			this.active = account.isActive();
			this.passwordHash = account.getPasswordHash();
		}

		/** The id in the students or admins table, depending on {@link #getRole()}. */
		public Long getId() {
			return id;
		}

		public Role getRole() {
			return role;
		}

		/** "ROLE_ADMIN" is what hasRole("ADMIN") in SecurityConfig checks for. */
		@Override
		public Collection<? extends GrantedAuthority> getAuthorities() {
			return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
		}

		@Override
		public String getUsername() {
			return email;
		}

		@Override
		public String getPassword() {
			return passwordHash;
		}

		/** Disabled accounts fail login even with the right password. */
		@Override
		public boolean isEnabled() {
			return active;
		}

		/** Spring Security calls this after login, so the hash isn't kept in the session. */
		@Override
		public void eraseCredentials() {
			this.passwordHash = null;
		}

	}

}
