package com.isandt.backend.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns exceptions thrown by any controller into ProblemDetail JSON responses, so the
 * frontend always gets the same error shape: {"status": 404, "detail": "...", ...}.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@ExceptionHandler(NotFoundException.class)
	public ProblemDetail handleNotFound(NotFoundException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
	}

	@ExceptionHandler(TooManyAttemptsException.class)
	public ProblemDetail handleTooManyAttempts(TooManyAttemptsException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
	}

	@ExceptionHandler(ConflictException.class)
	public ProblemDetail handleConflict(ConflictException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, ex.getMessage());
	}

	/**
	 * Two people changed the same record at the same moment (for example, two students claimed one
	 * task). The @Version check let the first one through and stopped this one.
	 */
	@ExceptionHandler(ObjectOptimisticLockingFailureException.class)
	public ProblemDetail handleSimultaneousChange(ObjectOptimisticLockingFailureException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"Someone else changed this at the same moment. Refresh and try again.");
	}

	/**
	 * The email server couldn't be reached or refused the email. The surrounding @Transactional
	 * method rolls back, so nothing was saved (for example, the student wasn't added). The real
	 * cause goes to the log; the user gets a plain explanation.
	 */
	@ExceptionHandler(MailException.class)
	public ProblemDetail handleMail(MailException ex) {
		log.error("Sending an email failed", ex);
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"The email couldn't be sent, so nothing was saved. Please try again; if it keeps failing, check the email settings.");
	}

	/**
	 * Failed login. The message is the same whatever went wrong (unknown email, wrong password,
	 * disabled account), so it can't be used to find out which emails have accounts.
	 */
	@ExceptionHandler(ForbiddenException.class)
	public ProblemDetail handleForbidden(ForbiddenException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, ex.getMessage());
	}

	@ExceptionHandler(AuthenticationException.class)
	public ProblemDetail handleAuthentication(AuthenticationException ex) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
	}

	/**
	 * Failed @Valid checks on a request body. Adds an "errors" map of field name to message,
	 * so the frontend can show each message next to its form field.
	 */
	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		ex.getBindingResult().getFieldErrors()
				.forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));

		ProblemDetail body = ex.getBody();
		body.setDetail("One or more fields are invalid.");
		body.setProperty("errors", errors);
		return handleExceptionInternal(ex, body, headers, status, request);
	}

	/**
	 * Thrown when a requested record doesn't exist. Returned to the client as 404 Not Found.
	 */
	public static class NotFoundException extends RuntimeException {

		public NotFoundException(String message) {
			super(message);
		}

	}

	/**
	 * Thrown when a request breaks a business rule or clashes with the current state
	 * (email already registered, task already claimed). Returned to the client as 409 Conflict.
	 */
	public static class ConflictException extends RuntimeException {

		public ConflictException(String message) {
			super(message);
		}

	}

	/** The request is understood but not allowed for this person. Becomes a 403 with the message shown to the user. */
	public static class ForbiddenException extends RuntimeException {

		public ForbiddenException(String message) {
			super(message);
		}

	}

	/** Too many tries in a short time (wrong passwords, reset requests). Returned as 429 Too Many Requests. */
	public static class TooManyAttemptsException extends RuntimeException {

		public TooManyAttemptsException(String message) {
			super(message);
		}

	}

}
