package com.isandt.backend.repo;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.isandt.backend.entity.Account;
import com.isandt.backend.entity.ActivityEntry;
import com.isandt.backend.entity.Admin;
import com.isandt.backend.entity.AppSetting;
import com.isandt.backend.entity.AvailabilityBlock;
import com.isandt.backend.entity.Category;
import com.isandt.backend.entity.Holiday;
import com.isandt.backend.entity.InventoryTransaction;
import com.isandt.backend.entity.Item;
import com.isandt.backend.entity.KeptDay;
import com.isandt.backend.entity.PasswordToken;
import com.isandt.backend.entity.PendingReturn;
import com.isandt.backend.entity.PlannedItem.PlannedItemStatus;
import com.isandt.backend.entity.PlannedItem;
import com.isandt.backend.entity.ScheduleRequest.ScheduleRequestStatus;
import com.isandt.backend.entity.ScheduleRequest;
import com.isandt.backend.entity.Semester;
import com.isandt.backend.entity.ShiftChangeRequest;
import com.isandt.backend.entity.ShiftException;
import com.isandt.backend.entity.ShiftPattern;
import com.isandt.backend.entity.StockLevel;
import com.isandt.backend.entity.StorageLocation;
import com.isandt.backend.entity.Student;
import com.isandt.backend.entity.Task.TaskStatus;
import com.isandt.backend.entity.Task;
import com.isandt.backend.entity.TaskEvent;
import com.isandt.backend.entity.TaskOffer;
import com.isandt.backend.entity.TimeOffRequest.TimeOffStatus;
import com.isandt.backend.entity.TimeOffRequest;

/**
 * Every Spring Data repository, one per entity. Spring writes the code for each method from its name
 * or its @Query. (Nested repositories are found because of considerNestedRepositories on the
 * application class.)
 */
public final class Repositories {

	private Repositories() {
	}

	public interface ActivityRepository extends JpaRepository<ActivityEntry, Long>, JpaSpecificationExecutor<ActivityEntry> {
	}

	public interface AdminRepository extends JpaRepository<Admin, Long> {

		Optional<Admin> findByEmail(String email);

		boolean existsByEmail(String email);

		List<Admin> findAllByOrderByLastNameAscFirstNameAsc();

	}

	public interface AppSettingRepository extends JpaRepository<AppSetting, String> {
	}

	public interface AvailabilityBlockRepository extends JpaRepository<AvailabilityBlock, Long> {

		List<AvailabilityBlock> findByStudentAndSemesterOrderByDayAscStartAsc(Student student, Semester semester);

		void deleteByStudentAndSemester(Student student, Semester semester);

		@Query("select count(distinct b.student) from AvailabilityBlock b where b.semester = ?1")
		long countStudentsBySemester(Semester semester);

	}

	public interface CategoryRepository extends JpaRepository<Category, Long> {

		List<Category> findAllByOrderByNameAsc();

		boolean existsByNameIgnoreCase(String name);

	}

	public interface HolidayRepository extends JpaRepository<Holiday, Long> {

		List<Holiday> findAllByOrderByDateAsc();

		/** A custom query in JPQL: like SQL, but written against entity and field names instead of tables. */
		@Query("select h.date from Holiday h")
		Set<LocalDate> findAllDates();

	}

	public interface InventoryTransactionRepository extends JpaRepository<InventoryTransaction, Long> {

		boolean existsByItem(Item item);

		boolean existsByLocation(StorageLocation location);

		/** Items and rooms with any stock history (they can't be deleted, only archived). */
		@Query("select distinct t.item.id from InventoryTransaction t")
		java.util.Set<Long> itemIdsWithHistory();

		@Query("select distinct t.location.id from InventoryTransaction t")
		java.util.Set<Long> locationIdsWithHistory();

		/** Newest first; the Pageable decides how many ("the latest 100"). */
		@Query("select t from InventoryTransaction t join fetch t.item join fetch t.location left join fetch t.admin left join fetch t.student order by t.occurredAt desc")
		List<InventoryTransaction> findLatest(Pageable page);

		@Query("select t from InventoryTransaction t join fetch t.item join fetch t.location left join fetch t.admin left join fetch t.student where t.item.id = ?1 order by t.occurredAt desc")
		List<InventoryTransaction> findLatestForItem(Long itemId, Pageable page);

	}

	public interface ItemRepository extends JpaRepository<Item, Long> {

		/**
		 * "join fetch" loads each item's category in the same query. Without it, reading
		 * item.getCategory().getName() for 50 items would run 50 extra queries (the "N+1 problem").
		 */
		@Query("select i from Item i join fetch i.category c order by c.name, i.name")
		List<Item> findAllWithCategory();

		boolean existsByCategory(Category category);

		boolean existsByCategoryAndNameIgnoreCase(Category category, String name);

		long countByCategory(Category category);

	}

	public interface KeptDayRepository extends JpaRepository<KeptDay, Long> {

		List<KeptDay> findByDateBetween(LocalDate from, LocalDate to);

		List<KeptDay> findByStudentAndSemester(Student student, Semester semester);

		@Modifying
		@Query("DELETE FROM KeptDay d WHERE d.student = :student AND d.semester = :semester AND d.date >= :from")
		void deleteFrom(Student student, Semester semester, LocalDate from);

	}

	public interface PasswordTokenRepository extends JpaRepository<PasswordToken, Long> {

		Optional<PasswordToken> findByTokenHash(String tokenHash);

		List<PasswordToken> findByStudentAndUsedAtIsNull(Student student);

		List<PasswordToken> findByAdminAndUsedAtIsNull(Admin admin);

		/** A default method: plain Java inside the interface, choosing the right query for the account type. */
		default List<PasswordToken> findUnusedFor(Account account) {
			return account instanceof Admin admin ? findByAdminAndUsedAtIsNull(admin)
					: findByStudentAndUsedAtIsNull((Student) account);
		}

	}

	public interface PendingReturnRepository extends JpaRepository<PendingReturn, Long> {

		/** Everything still out, oldest first, with its task (and who did it) in the same query. */
		@Query("select p from PendingReturn p join fetch p.task t left join fetch t.assignee where p.returnedAt is null order by p.createdAt, p.id")
		List<PendingReturn> findOutstanding();

	}

	public interface PlannedItemRepository extends JpaRepository<PlannedItem, Long> {

		@Query("select p from PlannedItem p join fetch p.item join fetch p.location where p.taskId = ?1 order by p.id")
		List<PlannedItem> findByTask(Long taskId);

		@Query("select p from PlannedItem p join fetch p.item join fetch p.location where p.taskId in ?1 order by p.id")
		List<PlannedItem> findByTasks(Collection<Long> taskIds);

		List<PlannedItem> findByStatus(PlannedItemStatus status);

		@Query("select p from PlannedItem p join fetch p.item join fetch p.location where p.status = ?1 order by p.id")
		List<PlannedItem> findByStatusWithDetails(PlannedItemStatus status);

		boolean existsByItem(Item item);

		boolean existsByLocation(StorageLocation location);

		/** Items and rooms a task has used or planned (they can't be deleted). */
		@Query("select distinct p.item.id from PlannedItem p")
		java.util.Set<Long> itemIdsUsed();

		@Query("select distinct p.location.id from PlannedItem p")
		java.util.Set<Long> locationIdsUsed();

	}

	public interface ScheduleRequestRepository extends JpaRepository<ScheduleRequest, Long> {

		Optional<ScheduleRequest> findFirstByStudentAndSemesterOrderBySubmittedAtDesc(Student student, Semester semester);

		@Query("select r from ScheduleRequest r join fetch r.student join fetch r.semester where r.status = ?1 order by r.submittedAt")
		List<ScheduleRequest> findByStatusWithDetails(ScheduleRequestStatus status);

		long countBySemester(Semester semester);

	}

	public interface SemesterRepository extends JpaRepository<Semester, Long> {

		List<Semester> findAllByOrderByStartDateDesc();

		boolean existsByNameIgnoreCase(String name);

	}

	public interface ShiftChangeRepository extends JpaRepository<ShiftChangeRequest, Long> {

		List<ShiftChangeRequest> findByStatusOrderBySubmittedAtAsc(ShiftChangeRequest.Status status);

		List<ShiftChangeRequest> findTop50ByStudentOrderBySubmittedAtDesc(Student student);

		long countByStatus(ShiftChangeRequest.Status status);

		long countBySemester(Semester semester);

	}

	public interface ShiftExceptionRepository extends JpaRepository<ShiftException, Long> {

		List<ShiftException> findByDateBetween(LocalDate from, LocalDate to);

		List<ShiftException> findByStudentAndDateBetweenOrderByDateAsc(Student student, LocalDate from, LocalDate to);

	}

	public interface ShiftPatternRepository extends JpaRepository<ShiftPattern, Long> {

		List<ShiftPattern> findByStudentAndSemesterOrderByDayAscStartAsc(Student student, Semester semester);

		List<ShiftPattern> findBySemesterIn(Collection<Semester> semesters);

		void deleteByStudentAndSemester(Student student, Semester semester);

	}

	public interface StockLevelRepository extends JpaRepository<StockLevel, Long> {

		@Query("select s from StockLevel s join fetch s.location")
		List<StockLevel> findAllWithLocation();

		@Query("select s from StockLevel s join fetch s.location where s.item = ?1")
		List<StockLevel> findByItemWithLocation(Item item);

		/**
		 * Locks the row until the transaction ends (SQL "SELECT ... FOR UPDATE"). If two admins change
		 * the same item in the same room at once, the second waits for the first, then sees its result,
		 * instead of both starting from the same old count and one change being lost.
		 */
		@Lock(LockModeType.PESSIMISTIC_WRITE)
		Optional<StockLevel> findByItemAndLocation(Item item, StorageLocation location);

		List<StockLevel> findByLocation(StorageLocation location);

		/** The same lookup without the lock, for reading only (how many are in this room?). */
		@Query("select s from StockLevel s where s.item = ?1 and s.location = ?2")
		Optional<StockLevel> findByItemAndLocationNoLock(Item item, StorageLocation location);

	}

	public interface StorageLocationRepository extends JpaRepository<StorageLocation, Long> {

		List<StorageLocation> findAllByOrderByBuildingAscRoomAsc();

		boolean existsByBuildingIgnoreCaseAndRoomIgnoreCase(String building, String room);

	}

	public interface StudentRepository extends JpaRepository<Student, Long> {

		Optional<Student> findByEmail(String email);

		boolean existsByEmail(String email);

		boolean existsByStudentId(String studentId);

		Optional<Student> findByCalendarToken(String calendarToken);

		List<Student> findAllByOrderByLastNameAscFirstNameAsc();

		/**
		 * Deletes straight in the database, after saving pending changes and forgetting loaded objects.
		 * Tasks already loaded may still point at this student; the database clears those links itself
		 * (ON DELETE SET NULL).
		 */
		@Modifying(flushAutomatically = true, clearAutomatically = true)
		@Query("delete from Student s where s.id = ?1")
		void deleteNow(Long id);

	}

	public interface TaskEventRepository extends JpaRepository<TaskEvent, Long> {

		List<TaskEvent> findByTaskOrderByOccurredAtAscIdAsc(Task task);

	}

	public interface TaskOfferRepository extends JpaRepository<TaskOffer, Long> {

		List<TaskOffer> findByStatusOrderByCreatedAtAsc(TaskOffer.Status status);

		List<TaskOffer> findByTaskAndStatus(Task task, TaskOffer.Status status);

		boolean existsByTaskAndStudentAndStatus(Task task, Student student, TaskOffer.Status status);

		List<TaskOffer> findTop50ByStudentOrderByCreatedAtDesc(Student student);

	}

	public interface TaskRepository extends JpaRepository<Task, Long> {

		/** Tasks starting in [from, to), with their assignee loaded in the same query. */
		@Query("select t from Task t left join fetch t.assignee where t.startAt >= ?1 and t.startAt < ?2 order by t.startAt")
		List<Task> findStartingBetween(Instant from, Instant to);

		@Query("select t from Task t left join fetch t.assignee where t.assignee = ?1 and t.status in ?2 and t.startAt >= ?3 order by t.startAt")
		List<Task> findForStudent(Student student, Collection<TaskStatus> statuses, Instant from);

		@Query("select t from Task t where t.status = ?1 and t.startAt >= ?2 order by t.startAt")
		List<Task> findByStatusFrom(TaskStatus status, Instant from);

		/** Tasks nobody has yet, from this time on. */
		default List<Task> findUnassignedFrom(Instant from) {
			return findByStatusFrom(TaskStatus.UNASSIGNED, from);
		}

	}

	public interface TimeOffRepository extends JpaRepository<TimeOffRequest, Long> {

		@Query("select r from TimeOffRequest r join fetch r.student where r.status = ?1 order by r.date, r.start")
		List<TimeOffRequest> findByStatusWithStudent(TimeOffStatus status);

		List<TimeOffRequest> findByStudentAndDateGreaterThanEqualOrderByDateDesc(Student student, LocalDate from);

		long countByStatus(TimeOffStatus status);

	}

}
