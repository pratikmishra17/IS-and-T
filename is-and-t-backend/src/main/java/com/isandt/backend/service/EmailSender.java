package com.isandt.backend.service;

import java.io.UnsupportedEncodingException;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailPreparationException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import com.isandt.backend.service.EmailSender.EmailMessage;

/**
 * Sends an email. Services depend on this interface, not on a specific implementation,
 * so switching from the console to real SMTP later doesn't touch any business code.
 */
public interface EmailSender {

	void send(EmailMessage message);

	record EmailMessage(String to, String subject, String body) {
	}

	/**
	 * Writes emails to the console instead of sending them. Used when no email account is configured
	 * (see EmailConfig).
	 */
	public static class ConsoleEmailSender implements EmailSender {

		private static final Logger log = LoggerFactory.getLogger(ConsoleEmailSender.class);

		@Override
		public void send(EmailMessage message) {
			log.info("""

					----- Email (console only, not sent) -----
					To:      {}
					Subject: {}

					{}
					------------------------------------------""", message.to(), message.subject(), message.body());
		}

	}

	/**
	 * Sends real emails through an SMTP server (Gmail, configured by the spring.mail.* settings).
	 * Every email comes from the same address, whichever admin's action triggered it.
	 */
	public static class SmtpEmailSender implements EmailSender {

		private final JavaMailSender mailSender;

		private final String fromAddress;

		private final String fromName;

		public SmtpEmailSender(JavaMailSender mailSender, String fromAddress, String fromName) {
			this.mailSender = mailSender;
			this.fromAddress = fromAddress;
			this.fromName = fromName;
		}

		/** Throws a MailException if the server can't be reached or refuses the email. */
		@Override
		public void send(EmailMessage message) {
			MimeMessage mime = mailSender.createMimeMessage();
			try {
				MimeMessageHelper helper = new MimeMessageHelper(mime, "UTF-8");
				// Shown in the inbox as: IS&T Portal <gomesalister98@gmail.com>
				helper.setFrom(fromAddress, fromName);
				helper.setTo(message.to());
				helper.setSubject(message.subject());
				helper.setText(message.body());
			}
			catch (MessagingException | UnsupportedEncodingException ex) {
				throw new MailPreparationException("Could not build the email to " + message.to(), ex);
			}
			mailSender.send(mime);
		}

	}

}
