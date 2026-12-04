package com.isandt.backend.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.dto.ScheduleDtos.TimeBlock;
import com.isandt.backend.entity.Account;
import com.isandt.backend.entity.Admin;
import com.isandt.backend.entity.PasswordToken.TokenPurpose;
import com.isandt.backend.entity.Semester;
import com.isandt.backend.entity.ShiftPattern;
import com.isandt.backend.entity.Student;
import com.isandt.backend.repo.Repositories.AdminRepository;
import com.isandt.backend.repo.Repositories.ShiftPatternRepository;
import com.isandt.backend.repo.Repositories.StudentRepository;
import com.isandt.backend.service.AuthServices.PasswordTokenService;
import com.isandt.backend.service.CalendarServices.SemesterService;
import com.isandt.backend.service.Events.ShiftsChanged;
import com.isandt.backend.service.ScheduleServices.ShiftRules;
import com.isandt.backend.service.UserServices.AccountEmails;

/**
 * Test data loaded in development only: accounts and sample shifts.
 */
public final class DevData {

	private DevData() {
	}

	/**
	 * Development only (@Profile("dev")): makes sure a fresh database has an admin to log in with.
	 * It only ever creates that account; an existing one is left exactly as it is (its password is
	 * never reset). No password is stored in the code or in git:
	 * <ul>
	 * <li>with DEV_ADMIN_PASSWORD set, the account starts with that password and must change it at first login;</li>
	 * <li>without it, a set-password link is emailed to the admin's address.</li>
	 * </ul>
	 */
	@Component
	@Profile("dev")
	public static class DevDataSeeder implements ApplicationRunner {

		private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);

		private final AdminRepository admins;

		private final StudentRepository students;

		private final PasswordEncoder passwordEncoder;

		private final PasswordTokenService passwordTokens;

		private final AccountEmails emails;

		private final String email;

		private final String password;

		private final String firstName;

		private final String lastName;

		public DevDataSeeder(AdminRepository admins, StudentRepository students, PasswordEncoder passwordEncoder,
				PasswordTokenService passwordTokens, AccountEmails emails, @Value("${app.seed.admin-email}") String email,
				@Value("${app.seed.admin-password:}") String password, @Value("${app.seed.admin-first-name}") String firstName,
				@Value("${app.seed.admin-last-name}") String lastName) {
			this.admins = admins;
			this.students = students;
			this.passwordEncoder = passwordEncoder;
			this.passwordTokens = passwordTokens;
			this.emails = emails;
			this.email = Account.normalizeEmail(email);
			this.password = password;
			this.firstName = firstName;
			this.lastName = lastName;
		}

		@Override
		@Transactional
		public void run(ApplicationArguments args) {
			if (admins.findByEmail(email).isPresent()) {
				return;
			}
			if (students.findByEmail(email).isPresent()) {
				log.warn("Not creating the dev admin: {} is already a student account.", email);
				return;
			}

			Admin admin = new Admin(email, firstName, lastName, null);
			admin.changeReceivesDigest(true);
			admins.save(admin);
			if (password.isBlank()) {
				emails.added(admin, passwordTokens.issue(admin, TokenPurpose.SET_PASSWORD));
				log.info("Created the dev admin {}; a set-password link was emailed to it.", email);
			}
			else {
				admin.changePasswordHash(passwordEncoder.encode(password));
				admin.requirePasswordChange();
				log.info("Created the dev admin {} with DEV_ADMIN_PASSWORD; it must be changed at first login.", email);
			}
		}

	}

	/**
	 * Development only (@Profile("dev")): fills in the team's weekly shifts from a file
	 * (dev-data/weekly-shifts.csv), so they don't have to be typed into the admin portal by hand.
	 *
	 * Runs at every startup, and only ever adds: a student listed in the file gets those shifts for the
	 * current semester if they have no weekly shifts in it yet. Anyone who already has shifts is left
	 * exactly as they are, so edits made in the admin portal are never overwritten. A student added
	 * later gets their shifts at the next restart. Students are found by first name (plus a last-name
	 * initial if the file gives one); who was filled in, skipped or not found is written to the log.
	 */
	@Component
	@Profile("dev")
	public static class DevShiftImport implements ApplicationRunner {

		private static final Logger log = LoggerFactory.getLogger(DevShiftImport.class);

		private final StudentRepository students;

		private final ShiftPatternRepository patterns;

		private final SemesterService semesters;

		private final ApplicationEventPublisher events;

		private final Clock clock;

		private final Resource file;

		public DevShiftImport(StudentRepository students, ShiftPatternRepository patterns, SemesterService semesters,
				ApplicationEventPublisher events, Clock clock,
				@Value("${app.seed.weekly-shifts:classpath:dev-data/weekly-shifts.csv}") Resource file) {
			this.students = students;
			this.patterns = patterns;
			this.semesters = semesters;
			this.events = events;
			this.clock = clock;
			this.file = file;
		}

		@Override
		@Transactional
		public void run(ApplicationArguments args) {
			// Dev convenience only: whatever goes wrong here is logged, and never stops the app from starting.
			try {
				load();
			}
			catch (IOException | RuntimeException problem) {
				log.warn("Weekly shifts from {} not loaded: {}", file.getFilename(), problem.getMessage());
			}
		}

		private void load() throws IOException {
			if (!file.exists()) {
				return;
			}
			Optional<Semester> current = semesters.containing(LocalDate.now(clock));
			if (current.isEmpty()) {
				log.info("Weekly shifts from {} not loaded: today isn't in a semester. Add one in Shifts & Tasks → Calendar, then restart.",
						file.getFilename());
				return;
			}
			Semester semester = current.get();
			List<Student> everyone = students.findAll().stream().filter(Student::isActive).toList();

			List<String> filled = new ArrayList<>();
			List<String> kept = new ArrayList<>();
			List<String> notFound = new ArrayList<>();
			read(file.getContentAsString(StandardCharsets.UTF_8)).forEach((name, shifts) -> {
				List<Student> found = everyone.stream().filter(s -> matches(name, s.getFirstName(), s.getLastName())).toList();
				if (found.size() != 1) {
					notFound.add(found.isEmpty() ? name : name + " (more than one student matches)");
					return;
				}
				Student student = found.getFirst();
				if (!patterns.findByStudentAndSemesterOrderByDayAscStartAsc(student, semester).isEmpty()) {
					kept.add(name);
					return;
				}
				ShiftRules.check(shifts, true, name + "'s shift"); // the same rules as the admin portal
				shifts.forEach(block -> patterns.save(new ShiftPattern(student, semester, block)));
				events.publishEvent(new ShiftsChanged(student.getId()));
				filled.add(name + " (" + ShiftRules.formatHours(ShiftRules.hours(shifts)) + " h)");
			});

			if (!filled.isEmpty()) {
				log.info("Weekly shifts for {} filled in from {}: {}", semester.getName(), file.getFilename(), String.join(", ", filled));
			}
			if (!kept.isEmpty()) {
				log.info("Already had weekly shifts for {}, left as they are: {}", semester.getName(), String.join(", ", kept));
			}
			if (!notFound.isEmpty()) {
				log.info("No student found for {} in {}. Add them on the Users page, then restart to fill in their shifts.",
						String.join(", ", notFound), file.getFilename());
			}
		}

		/**
		 * The file's shifts by student, in file order. Each line is "name, DAY, HH:mm, HH:mm"; blank lines
		 * and lines starting with # are skipped.
		 */
		public static Map<String, List<TimeBlock>> read(String csv) {
			Map<String, List<TimeBlock>> shifts = new LinkedHashMap<>();
			String[] lines = csv.split("\\R");
			for (int i = 0; i < lines.length; i++) {
				String line = lines[i].strip();
				if (line.isEmpty() || line.startsWith("#")) {
					continue;
				}
				String[] parts = line.split("\\s*,\\s*");
				if (parts.length != 4) {
					throw new IllegalArgumentException("line " + (i + 1) + " should be \"name, DAY, start, end\": " + line);
				}
				try {
					TimeBlock block = new TimeBlock(DayOfWeek.valueOf(parts[1].toUpperCase(Locale.ROOT)),
							LocalTime.parse(parts[2]), LocalTime.parse(parts[3]));
					shifts.computeIfAbsent(parts[0], name -> new ArrayList<>()).add(block);
				}
				catch (RuntimeException badValue) {
					throw new IllegalArgumentException("line " + (i + 1) + " has a day or time that can't be read: " + line);
				}
			}
			return shifts;
		}

		/** "Adam C" matches Adam Cruz; "Hetvi" matches any Hetvi. Ignores upper and lower case. */
		public static boolean matches(String name, String firstName, String lastName) {
			String[] parts = name.strip().split("\\s+", 2);
			if (!parts[0].equalsIgnoreCase(firstName.strip())) {
				return false;
			}
			return parts.length == 1 || lastName.strip().toUpperCase(Locale.ROOT).startsWith(parts[1].toUpperCase(Locale.ROOT));
		}

	}

}
