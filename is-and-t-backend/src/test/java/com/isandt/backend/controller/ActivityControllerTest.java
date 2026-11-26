package com.isandt.backend.controller;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import com.isandt.backend.controller.ActivityController.Activity;
import com.isandt.backend.entity.ActivityEntry;
import com.isandt.backend.service.ActivityLog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ActivityControllerTest {

	record Task(Long id, String title, String location) {
	}

	record Saved(Task result, List<String> warnings) {
	}

	record Person(Long id, String firstName, String lastName, String email) {
	}

	record TimeOff(Long id, String studentName, LocalDate date) {
	}

	record Nothing(int count) {
	}

	@Test
	void namesWhatARequestActedOnFromItsResponse() {
		assertThat(ActivityController.nameOf(new Task(1L, "Printer offline", "BU 201"))).isEqualTo("Printer offline");
		assertThat(ActivityController.nameOf(new Saved(new Task(1L, "Dock setup", "BU 1"), List.of()))).isEqualTo("Dock setup");
		assertThat(ActivityController.nameOf(new Person(2L, "Sam", "Lee", "sam@csuohio.edu"))).isEqualTo("Sam Lee");
		assertThat(ActivityController.nameOf(new TimeOff(3L, "Sam Lee", LocalDate.of(2026, 10, 20)))).isEqualTo("Sam Lee, Tue, Oct 20");
		assertThat(ActivityController.nameOf(new Nothing(4))).isNull();
		assertThat(ActivityController.nameOf(List.of("not a record"))).isNull();
		assertThat(ActivityController.nameOf(null)).isNull();
	}

	private final ActivityLog log = mock(ActivityLog.class);

	private final ActivityController controller = new ActivityController(log);

	static class Endpoints {

		@Activity("Set a password from an email link")
		void setPassword() {
		}

	}

	@Test
	void anEntryNamesWhoTheRequestWasFor_notWhoeverIsLoggedInOnThatBrowser() throws NoSuchMethodException {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/auth/set-password");
		ActivityEntry.Actor hetvi = new ActivityEntry.Actor("STUDENT", 1L, "Hetvi Shah", "hetvi@isandt.test");
		request.setAttribute(ActivityLog.ACTOR, hetvi);
		HandlerMethod endpoint = new HandlerMethod(new Endpoints(), Endpoints.class.getDeclaredMethod("setPassword"));

		controller.afterCompletion(request, new MockHttpServletResponse(), endpoint, null);

		verify(log).record(eq(hetvi), eq("Set a password from an email link"), isNull(), eq("POST"),
				eq("/api/auth/set-password"), eq(200), isNull(), any());
		verify(log, never()).record(isNull(com.isandt.backend.config.SecurityConfig.AuthenticatedUser.class), any(), any(), any(), any(),
				anyInt(), any(), any());
	}

}
