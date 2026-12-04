package com.isandt.backend.controller;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.dto.CalendarDtos.HolidayChanges;
import com.isandt.backend.dto.CalendarDtos.HolidayEdit;
import com.isandt.backend.dto.CalendarDtos.HolidayRequest;
import com.isandt.backend.dto.CalendarDtos.HolidayResponse;
import com.isandt.backend.dto.CalendarDtos.SemesterDetails;
import com.isandt.backend.dto.CalendarDtos.SemesterResponse;
import com.isandt.backend.service.ActivityLog;
import com.isandt.backend.service.CalendarServices.HolidayService;
import com.isandt.backend.service.CalendarServices.SemesterService;

/**
 * Semesters and holidays: the semester calendar admins manage (/api/admin/semesters, /api/admin/holidays).
 */
@RestController
public class CalendarController {

	private final HolidayService holidayService;

	private final SemesterService semesterService;

	public CalendarController(HolidayService holidayService, SemesterService semesterService) {
		this.holidayService = holidayService;
		this.semesterService = semesterService;
	}

	// ---- Holidays (/api/admin/holidays) ----

	@GetMapping("/api/admin/holidays")
	public List<HolidayResponse> listHolidays() {
		return holidayService.list();
	}

	@Activity("Added a holiday")
	@PostMapping("/api/admin/holidays")
	public HolidayChanges addHolidays(@Valid @RequestBody HolidayRequest request) {
		return holidayService.add(request);
	}

	/**
	 * A file upload arrives as "multipart/form-data" (like an HTML form with a file field), not JSON.
	 * Spring hands it over as a MultipartFile; files over 1 MB are refused by Spring's default limit.
	 */
	@Activity("Imported holidays from a calendar file")
	@PostMapping("/api/admin/holidays/import")
	public HolidayChanges importHolidays(@RequestParam("file") MultipartFile file) throws IOException {
		ActivityLog.about(file.getOriginalFilename());
		return holidayService.importIcs(new String(file.getBytes(), StandardCharsets.UTF_8));
	}

	@Activity("Changed a holiday")
	@PutMapping("/api/admin/holidays")
	public HolidayChanges editHoliday(@Valid @RequestBody HolidayEdit edit) {
		return holidayService.edit(edit);
	}

	@Activity("Deleted a holiday")
	@DeleteMapping("/api/admin/holidays/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteHoliday(@PathVariable Long id) {
		holidayService.delete(id);
	}

	// ---- Semesters (/api/admin/semesters) ----

	@GetMapping("/api/admin/semesters")
	public List<SemesterResponse> listSemesters() {
		return semesterService.list();
	}

	@Activity("Added a semester")
	@PostMapping("/api/admin/semesters")
	@ResponseStatus(HttpStatus.CREATED)
	public SemesterResponse createSemester(@Valid @RequestBody SemesterDetails details) {
		return semesterService.create(details);
	}

	@Activity("Changed a semester")
	@PutMapping("/api/admin/semesters/{id}")
	public SemesterResponse updateSemester(@PathVariable Long id, @Valid @RequestBody SemesterDetails details) {
		return semesterService.update(id, details);
	}

	@Activity("Deleted a semester")
	@DeleteMapping("/api/admin/semesters/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void deleteSemester(@PathVariable Long id) {
		semesterService.delete(id);
	}

}
