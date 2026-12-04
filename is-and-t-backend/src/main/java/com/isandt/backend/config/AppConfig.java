package com.isandt.backend.config;

import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;

import com.isandt.backend.repo.Repositories;
import com.isandt.backend.service.EmailSender.ConsoleEmailSender;
import com.isandt.backend.service.EmailSender.SmtpEmailSender;
import com.isandt.backend.service.EmailSender;

/**
 * App-wide setup: the clock, scheduled jobs, which email sender to use, and production safety checks.
 */
public final class AppConfig {

	private AppConfig() {
	}

	/**
	 * The one Clock the whole app asks for "now" and "today", in the campus time zone. Asking a Clock
	 * instead of calling LocalDate.now() directly also lets tests pretend it's any date they like.
	 */
	@Configuration
	public static class TimeConfig {

		@Bean
		public Clock clock(@Value("${app.time-zone}") String timeZone) {
			return Clock.system(ZoneId.of(timeZone));
		}

	}

	/** Turns on @Scheduled methods (the daily digest). */
	@Configuration
	@EnableScheduling
	public static class SchedulingConfig {
	}

	/**
	 * Decides at startup which EmailSender the whole app uses. Services only know the EmailSender
	 * interface, so this is the one place that changes when the way email is sent changes.
	 */
	@Configuration
	public static class EmailConfig {

		private static final Logger log = LoggerFactory.getLogger(EmailConfig.class);

		/**
		 * Real emails when a Gmail App Password is set (GMAIL_APP_PASSWORD), otherwise the console.
		 * The fallback lets anyone run the app without the sending account's credentials.
		 */
		@Bean
		public EmailSender emailSender(ObjectProvider<JavaMailSender> mailSender, @Value("${spring.mail.password:}") String password,
				@Value("${app.mail.from}") String fromAddress, @Value("${app.mail.from-name}") String fromName) {
			JavaMailSender smtp = mailSender.getIfAvailable();
			if (smtp == null || password.isBlank()) {
				log.warn("GMAIL_APP_PASSWORD is not set: emails will be printed to the console, not sent.");
				return new ConsoleEmailSender();
			}
			log.info("Emails will be sent from {} <{}>.", fromName, fromAddress);
			return new SmtpEmailSender(smtp, fromAddress, fromName);
		}

	}

	/**
	 * Production only: refuses to start with settings that are fine on a laptop but unsafe on a server,
	 * instead of starting and quietly running insecurely.
	 */
	@Component
	@Profile("prod")
	public static class ProductionSafetyCheck implements InitializingBean {

		private final String frontendUrl;

		private final boolean secureCookies;

		private final String mailPassword;

		private final String databaseUser;

		public ProductionSafetyCheck(@Value("${app.frontend-url:}") String frontendUrl,
				@Value("${app.security.secure-cookies}") boolean secureCookies,
				@Value("${spring.mail.password:}") String mailPassword,
				@Value("${spring.datasource.username}") String databaseUser) {
			this.frontendUrl = frontendUrl;
			this.secureCookies = secureCookies;
			this.mailPassword = mailPassword;
			this.databaseUser = databaseUser;
		}

		@Override
		public void afterPropertiesSet() {
			List<String> problems = new ArrayList<>();
			if (!frontendUrl.startsWith("https://")) {
				problems.add("FRONTEND_URL must be an https:// address");
			}
			if (!secureCookies) {
				problems.add("cookies must be Secure (app.security.secure-cookies=true)");
			}
			if (mailPassword.isBlank()) {
				problems.add("email isn't configured (GMAIL_APP_PASSWORD); emails would only be printed to the log");
			}
			if (databaseUser.equals("postgres")) {
				problems.add("the app connects to the database as the superuser 'postgres'; use the limited app user (docs/db-roles.sql)");
			}
			if (!problems.isEmpty()) {
				throw new IllegalStateException("Unsafe production settings: " + String.join("; ", problems) + ".");
			}
		}

	}

	/**
	 * Finds the repositories. They are all nested in one file (Repositories), which Spring Data
	 * only looks inside when considerNestedRepositories is on.
	 */
	@Configuration
	@EnableJpaRepositories(basePackageClasses = Repositories.class, considerNestedRepositories = true)
	public static class JpaRepositoriesConfig {
	}

}
