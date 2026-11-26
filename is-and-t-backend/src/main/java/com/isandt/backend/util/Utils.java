package com.isandt.backend.util;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.isandt.backend.dto.TaskDtos;

/**
 * Small helpers with no state: date text, task text, and reading and writing calendar (.ics) files.
 */
public final class Utils {

	private Utils() {
	}

	/** Dates as people read them in messages, warnings and the activity log: "Wed, Nov 11". */
	public static final class Dates {

		private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US);

		private static final DateTimeFormatter DAY_WITH_YEAR = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US);

		private Dates() {
		}

		/** "Wed, Nov 11". */
		public static String day(LocalDate date) {
			return date.format(DAY);
		}

		/** "Nov 11, 2026", where the year matters (semesters). */
		public static String dayWithYear(LocalDate date) {
			return date.format(DAY_WITH_YEAR);
		}

		/** "Wed, Nov 11" or "Wed, Nov 11 to Fri, Nov 13". */
		public static String range(LocalDate from, LocalDate to) {
			return to == null || to.equals(from) ? day(from) : day(from) + " to " + day(to);
		}

	}

	/** How a task's optional details read in emails, calendar feeds and the digest. */
	public static final class TaskText {

		private TaskText() {
		}

		/** "Pat Doe, pat@csuohio.edu, 216-555-0100", leaving out what's empty; null if nothing was given. */
		public static String employee(String name, String email, String phone) {
			String text = Stream.of(name, email, phone).filter(Objects::nonNull).filter(s -> !s.isBlank())
				.collect(Collectors.joining(", "));
			return text.isEmpty() ? null : text;
		}

		/** "2 × Dual Monitors, Webcam"; null if there's nothing to bring. */
		public static String supplies(List<TaskDtos.SupplyResponse> supplies) {
			String text = supplies.stream()
				.map(s -> s.quantity() == 1 ? s.name() : s.quantity() + " × " + s.name())
				.collect(Collectors.joining(", "));
			return text.isEmpty() ? null : text;
		}

	}

	/**
	 * Writes an iCalendar (.ics) file, the format calendar apps subscribe to (the same format the
	 * holiday import reads). The rules that matter: lines end with CRLF, lines longer than 75 bytes are
	 * "folded" (continued on the next line after a space), and commas, semicolons, backslashes and
	 * newlines in text are escaped. Times are written in UTC (ending in Z), so no time-zone block is needed.
	 */
	public static final class IcsWriter {

		private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

		private final StringBuilder out = new StringBuilder();

		/** When the file was made; every event carries it as DTSTAMP. */
		private final Instant stamp;

		public IcsWriter(String calendarName, Instant stamp) {
			this.stamp = stamp;
			line("BEGIN:VCALENDAR");
			line("VERSION:2.0");
			line("PRODID:-//IS&T Portal//Schedule//EN");
			line("CALSCALE:GREGORIAN");
			line("X-WR-CALNAME:" + escape(calendarName));
			line("REFRESH-INTERVAL;VALUE=DURATION:PT1H");
			line("X-PUBLISHED-TTL:PT1H");
		}

		public IcsWriter event(String uid, Instant start, Instant end, String summary, String location, String description) {
			line("BEGIN:VEVENT");
			line("UID:" + uid);
			line("DTSTAMP:" + UTC.format(stamp));
			line("DTSTART:" + UTC.format(start));
			line("DTEND:" + UTC.format(end));
			line("SUMMARY:" + escape(summary));
			if (location != null) {
				line("LOCATION:" + escape(location));
			}
			if (description != null) {
				line("DESCRIPTION:" + escape(description));
			}
			line("END:VEVENT");
			return this;
		}

		public String finish() {
			line("END:VCALENDAR");
			return out.toString();
		}

		public static String escape(String text) {
			return text.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\r\n", "\\n").replace("\n", "\\n");
		}

		/** Adds a line, folding it every 75 bytes (UTF-8) as the format requires. */
		private void line(String text) {
			int bytes = 0;
			StringBuilder current = new StringBuilder();
			for (int i = 0; i < text.length(); i++) {
				char c = text.charAt(i);
				int size = String.valueOf(c).getBytes(StandardCharsets.UTF_8).length;
				if (bytes + size > 75) {
					out.append(current).append("\r\n ");
					current.setLength(0);
					bytes = 1; // the leading space counts
				}
				current.append(c);
				bytes += size;
			}
			out.append(current).append("\r\n");
		}

	}

	/**
	 * Reads the all-day events out of an iCalendar (.ics) file, the format calendar apps export.
	 * An .ics file is plain text, one "NAME;PARAMS:VALUE" property per line; each event sits between
	 * BEGIN:VEVENT and END:VEVENT:
	 *
	 * <pre>
	 * BEGIN:VEVENT
	 * DTSTART;VALUE=DATE:20261126      all-day events have a date with no time
	 * DTEND;VALUE=DATE:20261128        the end is exclusive: this event is the 26th and 27th
	 * SUMMARY:Thanksgiving Break
	 * END:VEVENT
	 * </pre>
	 *
	 * Events with a time of day (a meeting at 9am) aren't holidays and are skipped, as are repeating
	 * rules (RRULE): only each event's own dates are used.
	 */
	public static final class IcsHolidayParser {

		/** Longest single event that is expanded into days, so a malformed file can't create thousands. */
		public static final int MAX_EVENT_DAYS = 60;

		public record ParsedHoliday(LocalDate date, String name) {
		}

		private IcsHolidayParser() {
		}

		public static List<ParsedHoliday> parse(String ics) {
			// Long lines are "folded": continued on the next line, which then starts with a space or tab.
			String unfolded = ics.replace("\r\n", "\n").replaceAll("\n[ \t]", "");

			List<ParsedHoliday> holidays = new ArrayList<>();
			boolean inEvent = false;
			String name = null;
			LocalDate start = null;
			LocalDate end = null;

			for (String line : unfolded.split("\n")) {
				if (line.equals("BEGIN:VEVENT")) {
					inEvent = true;
					name = null;
					start = null;
					end = null;
				}
				else if (line.equals("END:VEVENT")) {
					if (start != null) {
						LocalDate last = (end == null || !end.isAfter(start)) ? start : end.minusDays(1);
						for (LocalDate day = start; !day.isAfter(last) && day.isBefore(start.plusDays(MAX_EVENT_DAYS)); day = day.plusDays(1)) {
							holidays.add(new ParsedHoliday(day, name == null || name.isBlank() ? "Holiday" : name));
						}
					}
					inEvent = false;
				}
				else if (inEvent && line.indexOf(':') > 0) {
					String property = line.substring(0, line.indexOf(':')).split(";")[0].toUpperCase();
					String value = line.substring(line.indexOf(':') + 1).trim();
					switch (property) {
						case "SUMMARY" -> name = unescape(value);
						case "DTSTART" -> start = allDayDate(value);
						case "DTEND" -> end = allDayDate(value);
						default -> {
							// Other properties (DESCRIPTION, LOCATION, ...) aren't needed.
						}
					}
				}
			}
			return holidays;
		}

		/** "20261126" is an all-day date; "20261126T090000Z" has a time of day, so it's not a holiday. */
		private static LocalDate allDayDate(String value) {
			return value.matches("\\d{8}") ? LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE) : null;
		}

		/** In .ics text, commas, semicolons and backslashes are escaped with a backslash. */
		private static String unescape(String value) {
			return value.replace("\\n", " ").replace("\\N", " ").replace("\\,", ",").replace("\\;", ";")
					.replace("\\\\", "\\").trim();
		}

	}

}
