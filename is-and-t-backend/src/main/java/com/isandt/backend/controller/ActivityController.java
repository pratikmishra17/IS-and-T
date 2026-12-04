package com.isandt.backend.controller;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.RecordComponent;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.dto.ActivityDtos.ActivityPage;
import com.isandt.backend.entity.ActivityEntry;
import com.isandt.backend.service.ActivityLog;
import com.isandt.backend.util.Utils.Dates;

/**
 * Everything the web layer does for the activity log. ActivityLog (the service) stores and
 * searches entries; this class decides what goes into them:
 * <ol>
 * <li>{@code GET /api/admin/activity} lets admins search the log.</li>
 * <li>{@link Activity @Activity("Created a task")} on an endpoint says how it reads in the log.</li>
 * <li>Just before a response is sent ({@link #beforeBodyWrite}), it notes what the request acted on
 * (a task's title, a person's name) or, for an error, the message the person saw.</li>
 * <li>Once a request that changed something is finished ({@link #afterCompletion}), it writes the
 * entry: who, what, on what, the HTTP status and, if it failed, why. Reads (GET) aren't logged.</li>
 * </ol>
 */
@RestController
@ControllerAdvice
public class ActivityController implements ResponseBodyAdvice<Object>, HandlerInterceptor, WebMvcConfigurer {

	/**
	 * How an endpoint reads in the activity log. Every endpoint that changes something has one
	 * (ActivityLabelsTest checks).
	 */
	@Documented
	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.METHOD)
	public @interface Activity {

		/** What was done, in the past tense, starting with a capital: "Created a task". */
		String value();

	}

	private static final Logger log = LoggerFactory.getLogger(ActivityController.class);

	private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

	private final ActivityLog activityLog;

	public ActivityController(ActivityLog activityLog) {
		this.activityLog = activityLog;
	}

	// ---- The endpoint ----

	/** GET /api/admin/activity?q=sam&who=students&failed=true&page=0 (admins only, like all /api/admin). */
	@GetMapping("/api/admin/activity")
	public ActivityPage list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "all") String who,
			@RequestParam(defaultValue = "false") boolean failed, @RequestParam(defaultValue = "0") int page) {
		return activityLog.search(q, who, failed, page);
	}

	// ---- Step 1: note what a request acted on, from its response ----

	@Override
	public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
		return true;
	}

	/** Reads the response to fill in the log entry; the response itself is passed on untouched. */
	@Override
	public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
			Class<? extends HttpMessageConverter<?>> converterType, ServerHttpRequest request, ServerHttpResponse response) {
		if (request instanceof ServletServerHttpRequest servlet && !"GET".equals(servlet.getServletRequest().getMethod())) {
			HttpServletRequest http = servlet.getServletRequest();
			if (body instanceof ProblemDetail problem) {
				http.setAttribute(ActivityLog.REASON, problem.getDetail());
			}
			else if (http.getAttribute(ActivityLog.TARGET) == null && nameOf(body) instanceof String name) {
				http.setAttribute(ActivityLog.TARGET, name);
			}
		}
		return body;
	}

	/**
	 * A readable name for a response: its title, name or label; a person's first and last name; a
	 * student's name and the date (time off). Saved results are looked inside. Null if none.
	 */
	public static String nameOf(Object body) {
		if (body == null || !body.getClass().isRecord()) {
			return null;
		}
		if (part(body, "result") instanceof Object inner && inner != body && nameOf(inner) instanceof String name) {
			return name;
		}
		for (String field : new String[] { "title", "name", "itemName", "label" }) {
			if (part(body, field) instanceof String text && !text.isBlank()) {
				return text;
			}
		}
		if (part(body, "firstName") instanceof String first) {
			return (first + " " + (part(body, "lastName") instanceof String last ? last : "")).strip();
		}
		if (part(body, "studentName") instanceof String student) {
			return part(body, "date") instanceof LocalDate date ? student + ", " + Dates.day(date) : student;
		}
		return null;
	}

	/** One field of a record, or null if it has none by that name. */
	private static Object part(Object record, String field) {
		for (RecordComponent component : record.getClass().getRecordComponents()) {
			if (component.getName().equals(field)) {
				try {
					component.getAccessor().setAccessible(true);
					return component.getAccessor().invoke(record);
				}
				catch (ReflectiveOperationException | RuntimeException unreadable) {
					return null;
				}
			}
		}
		return null;
	}

	// ---- Step 2: write the entry once the request is finished ----

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).addPathPatterns("/api/**");
	}

	/** Called by Spring MVC after every request, whether it worked or not. */
	@Override
	public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
		if (READS.contains(request.getMethod()) || !(handler instanceof HandlerMethod endpoint)) {
			return;
		}
		try {
			Activity label = endpoint.getMethodAnnotation(Activity.class);
			String action = label != null ? label.value() : request.getMethod() + " " + request.getRequestURI();
			// An exception nothing turned into a response is a server error, whatever the status says so far.
			int status = ex != null && response.getStatus() < 400 ? 500 : response.getStatus();
			String reason = (String) request.getAttribute(ActivityLog.REASON);
			if (request.getAttribute(ActivityLog.ACTOR) instanceof ActivityEntry.Actor actingFor) {
				activityLog.record(actingFor, action, target(request), request.getMethod(), request.getRequestURI(), status,
						reason, request.getRemoteAddr());
			}
			else {
				activityLog.record(currentUser(), action, target(request), request.getMethod(), request.getRequestURI(),
						status, reason, request.getRemoteAddr());
			}
		}
		catch (RuntimeException problem) {
			// The log must never get in the way of the app.
			log.warn("Couldn't write to the activity log: {}", problem.getMessage());
		}
	}

	/** Who is logged in (after a login, the person who just logged in), or null. */
	private static AuthenticatedUser currentUser() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		return authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user ? user : null;
	}

	/** What the request acted on: a name if one was found, otherwise the id from the address ("#12"). */
	private static String target(HttpServletRequest request) {
		if (request.getAttribute(ActivityLog.TARGET) instanceof String named) {
			return named;
		}
		if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables
				&& !variables.isEmpty()) {
			Object id = variables.containsKey("id") ? variables.get("id") : variables.values().iterator().next();
			return "#" + id;
		}
		return null;
	}

}
