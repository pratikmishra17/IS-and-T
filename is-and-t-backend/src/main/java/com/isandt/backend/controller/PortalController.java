package com.isandt.backend.controller;

import java.time.LocalDate;
import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.isandt.backend.config.SecurityConfig.AuthenticatedUser;
import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.PortalDtos.FeedLink;
import com.isandt.backend.dto.PortalDtos.MyDay;
import com.isandt.backend.dto.PortalDtos.MyWeek;
import com.isandt.backend.dto.PortalDtos.StockLookup;
import com.isandt.backend.dto.PortalDtos.WeekHours;
import com.isandt.backend.service.PortalServices.CalendarFeedService;
import com.isandt.backend.service.PortalServices.MyPortalService;

/**
 * A student's own portal: today, this week, and the calendar feed their calendar app subscribes to.
 */
@RestController
public class PortalController {

	private final MyPortalService myPortalService;

	private final CalendarFeedService calendarFeedService;

	public PortalController(MyPortalService myPortalService, CalendarFeedService calendarFeedService) {
		this.myPortalService = myPortalService;
		this.calendarFeedService = calendarFeedService;
	}

	// ---- Today and this week (/api/me) ----

	@GetMapping("/api/me/today")
	public MyDay today(@AuthenticationPrincipal AuthenticatedUser me) {
		return myPortalService.today(me.getId());
	}

	/** GET /api/me/week?start=2026-10-19 (any day of that week); this week without start. */
	@GetMapping("/api/me/week")
	public MyWeek week(@RequestParam(required = false) LocalDate start, @AuthenticationPrincipal AuthenticatedUser me) {
		return myPortalService.week(me.getId(), start);
	}

	/** Read-only: what's in stock and where. Changing stock stays in the admin portal. */
	@GetMapping("/api/me/inventory")
	public List<StockLookup> inventory() {
		return myPortalService.stock();
	}

	@GetMapping("/api/me/schedule/hours")
	public List<WeekHours> semesterHours(@RequestParam Long semesterId, @AuthenticationPrincipal AuthenticatedUser me) {
		return myPortalService.semesterHours(me.getId(), semesterId);
	}

	// ---- Calendar feed ----

	private static final MediaType ICS = MediaType.parseMediaType("text/calendar;charset=UTF-8");



	@GetMapping("/api/me/calendar")
	public FeedLink link(@AuthenticationPrincipal AuthenticatedUser me) {
		return calendarFeedService.link(me.getId());
	}

	@Activity("Made a new calendar feed link")
	@PostMapping("/api/me/calendar/regenerate")
	public FeedLink regenerate(@AuthenticationPrincipal AuthenticatedUser me) {
		return calendarFeedService.regenerate(me.getId());
	}

	/** Public (see SecurityConfig): the token in the URL is the only key. */
	@GetMapping("/api/calendar/{token}.ics")
	public ResponseEntity<String> feed(@PathVariable String token) {
		return ResponseEntity.ok().contentType(ICS).body(calendarFeedService.feed(token));
	}

}
