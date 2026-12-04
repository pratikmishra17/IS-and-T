package com.isandt.backend.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.isandt.backend.dto.InventoryDtos.ItemResponse;
import com.isandt.backend.entity.Admin;
import com.isandt.backend.entity.Item.TrackingType;
import com.isandt.backend.repo.Repositories.AdminRepository;
import com.isandt.backend.service.EmailSender.EmailMessage;
import com.isandt.backend.service.InventoryServices.ItemService;
import com.isandt.backend.service.SettingsServices.DailyDigest;
import com.isandt.backend.service.SettingsServices.SettingsService;
import com.isandt.backend.service.TaskServices.AdminTaskService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DailyDigestTest {

	private static final ZoneId CLEVELAND = ZoneId.of("America/New_York");

	private static final LocalDate WEDNESDAY = LocalDate.of(2026, 10, 21);

	private final SettingsService settings = mock(SettingsService.class);

	private final AdminTaskService tasks = mock(AdminTaskService.class);

	private final ItemService items = mock(ItemService.class);

	private final AdminRepository admins = mock(AdminRepository.class);

	private final EmailSender sender = mock(EmailSender.class);

	private final com.isandt.backend.service.TimeOffServices.TimeOffService timeOff = mock(com.isandt.backend.service.TimeOffServices.TimeOffService.class);

	private final com.isandt.backend.service.ScheduleServices.ShiftChangeService changes = mock(com.isandt.backend.service.ScheduleServices.ShiftChangeService.class);

	private final Admin ada = new Admin("ada@example.com", "Ada", "Admin", null);

	@BeforeEach
	void adaGetsTheDigestAtEight() {
		ada.changeReceivesDigest(true);
		when(admins.findAllByOrderByLastNameAscFirstNameAsc()).thenReturn(List.of(ada));
		when(settings.digestTime()).thenReturn(LocalTime.of(8, 0));
		when(tasks.list(any(), any(), any())).thenReturn(List.of());
		when(tasks.backorders()).thenReturn(List.of());
		when(items.list()).thenReturn(List.of(new ItemResponse(1L, 1L, "Cables", "HDMI cable", null, null, TrackingType.COUNT, 5,
				Map.of(), false, 2, 0, 2, true, List.of(), true)));
	}

	@Test
	void beforeTheDigestTimeNothingIsSent() {
		when(settings.digestLastSent()).thenReturn(WEDNESDAY.minusDays(1));

		digestAt("07:59").tick();

		verify(sender, never()).send(any());
	}

	@Test
	void afterTheDigestTimeItIsSentOnceAndListsLowStock() {
		when(settings.digestLastSent()).thenReturn(WEDNESDAY.minusDays(1));

		digestAt("08:00").tick();

		ArgumentCaptor<EmailMessage> email = ArgumentCaptor.forClass(EmailMessage.class);
		verify(sender).send(email.capture());
		assertThat(email.getValue().to()).isEqualTo("ada@example.com");
		assertThat(email.getValue().body()).contains("HDMI cable: 2 left");
		assertThat(email.getValue().body()).contains("Unassigned in the next 4 days:\n  None.");
		verify(settings).markDigestSent(WEDNESDAY);
	}

	@Test
	void alreadySentTodayMeansNotAgain() {
		when(settings.digestLastSent()).thenReturn(WEDNESDAY);

		digestAt("09:30").tick();

		verify(sender, times(0)).send(any());
	}

	@Test
	void itListsWhatIsWaitingForAnAnswer() {
		when(timeOff.pendingCount()).thenReturn(2L);
		when(changes.pendingCount()).thenReturn(1L);

		String body = digestAt("08:00").compose(WEDNESDAY);

		assertThat(body).contains("  • 2 time-off requests\n  • 1 shift change");
		assertThat(body).doesNotContain("All clear");
	}

	private DailyDigest digestAt(String time) {
		Clock clock = Clock.fixed(WEDNESDAY.atTime(LocalTime.parse(time)).atZone(CLEVELAND).toInstant(), CLEVELAND);
		return new DailyDigest(settings, tasks, items, admins, sender, "http://localhost:4200", clock, timeOff, changes,
				mock(com.isandt.backend.service.TaskServices.TeamTaskService.class), mock(com.isandt.backend.service.ScheduleServices.AdminScheduleService.class));
	}

}
