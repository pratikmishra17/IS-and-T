package com.isandt.backend.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.isandt.backend.dto.InventoryDtos.BackorderResponse;
import com.isandt.backend.dto.InventoryDtos.CategoryRequest;
import com.isandt.backend.dto.InventoryDtos.CategoryResponse;
import com.isandt.backend.dto.InventoryDtos.ItemDetails;
import com.isandt.backend.dto.InventoryDtos.ItemResponse;
import com.isandt.backend.dto.InventoryDtos.LocationRequest;
import com.isandt.backend.dto.InventoryDtos.LocationResponse;
import com.isandt.backend.dto.InventoryDtos.PlannedItemResponse;
import com.isandt.backend.dto.InventoryDtos.PlannedLine;
import com.isandt.backend.dto.InventoryDtos.StockAdjustment;
import com.isandt.backend.dto.InventoryDtos.TransactionResponse;
import com.isandt.backend.entity.Category;
import com.isandt.backend.entity.InventoryTransaction.AdjustmentType;
import com.isandt.backend.entity.InventoryTransaction.TransactionReason;
import com.isandt.backend.entity.InventoryTransaction;
import com.isandt.backend.entity.Item;
import com.isandt.backend.entity.PlannedItem.PlannedItemStatus;
import com.isandt.backend.entity.PlannedItem;
import com.isandt.backend.entity.StockLevel;
import com.isandt.backend.entity.StorageLocation;
import com.isandt.backend.entity.Student;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.exception.ApiExceptionHandler.NotFoundException;
import com.isandt.backend.repo.Repositories.AdminRepository;
import com.isandt.backend.repo.Repositories.CategoryRepository;
import com.isandt.backend.repo.Repositories.InventoryTransactionRepository;
import com.isandt.backend.repo.Repositories.ItemRepository;
import com.isandt.backend.repo.Repositories.PlannedItemRepository;
import com.isandt.backend.repo.Repositories.StockLevelRepository;
import com.isandt.backend.repo.Repositories.StorageLocationRepository;

/**
 * Inventory.
 * <ul>
 * <li>ItemService: items and how many are in each room.</li>
 * <li>CatalogService: categories and rooms.</li>
 * <li>StockService: adding, removing and moving stock.</li>
 * <li>ReservationService: items set aside for tasks.</li>
 * </ul>
 */
public final class InventoryServices {

	private InventoryServices() {
	}

	/** Items: what's kept in stock, with their totals per room. */
	@Service
	public static class ItemService {

		private final ItemRepository items;

		private final StockLevelRepository stock;

		private final InventoryTransactionRepository transactions;

		private final CatalogService catalog;

		private final PlannedItemRepository planned;

		public ItemService(ItemRepository items, StockLevelRepository stock, InventoryTransactionRepository transactions,
				CatalogService catalog, PlannedItemRepository planned) {
			this.items = items;
			this.stock = stock;
			this.transactions = transactions;
			this.catalog = catalog;
			this.planned = planned;
		}

		/** Every item with its stock. Two queries in total, however many items there are. */
		@Transactional(readOnly = true)
		public List<ItemResponse> list() {
			Map<Long, List<StockLevel>> stockByItem = stock.findAllWithLocation().stream()
					.collect(Collectors.groupingBy(level -> level.getItem().getId()));
			Map<Long, Integer> reserved = reservedByItem();
			java.util.Set<Long> withHistory = new java.util.HashSet<>(transactions.itemIdsWithHistory());
			withHistory.addAll(planned.itemIdsUsed());
			return items.findAllWithCategory().stream()
					.map(item -> ItemResponse.from(item, stockByItem.getOrDefault(item.getId(), List.of()),
							reserved.getOrDefault(item.getId(), 0), withHistory.contains(item.getId())))
					.toList();
		}

		@Transactional
		public ItemResponse create(ItemDetails details) {
			Category category = catalog.findCategory(details.categoryId());
			requireNameFree(category, details.name());
			return ItemResponse.from(items.save(new Item(category, details)), List.of(), 0, false);
		}

		@Transactional
		public ItemResponse update(Long id, ItemDetails details) {
			Item item = find(id);
			Category category = catalog.findCategory(details.categoryId());
			boolean sameName = item.getCategory().getId().equals(category.getId())
					&& item.getName().equalsIgnoreCase(details.name().trim());
			if (!sameName) {
				requireNameFree(category, details.name());
			}
			item.update(category, details);
			return describe(item);
		}

		@Transactional
		public ItemResponse archive(Long id) {
			Item item = find(id);
			item.archive();
			return describe(item);
		}

		@Transactional
		public ItemResponse restore(Long id) {
			Item item = find(id);
			item.restore();
			return describe(item);
		}

		/** Only items that never had stock can be deleted; anything with history is archived instead. */
		@Transactional
		public void delete(Long id) {
			Item item = find(id);
			ActivityLog.about(item.getName());
			if (transactions.existsByItem(item) || planned.existsByItem(item)) {
				throw new ConflictException(item.getName() + " has stock or task history, so it can't be deleted. Archive it instead.");
			}
			items.delete(item);
		}

		public ItemResponse describe(Item item) {
			return ItemResponse.from(item, stock.findByItemWithLocation(item), reservedByItem().getOrDefault(item.getId(), 0),
					transactions.existsByItem(item) || planned.existsByItem(item));
		}

		/** Item id → how many are set aside for upcoming tasks. */
		private Map<Long, Integer> reservedByItem() {
			return planned.findByStatus(PlannedItemStatus.RESERVED).stream()
					.collect(Collectors.groupingBy(p -> p.getItem().getId(), Collectors.summingInt(PlannedItem::getQuantityPlanned)));
		}

		public Item find(Long id) {
			return items.findById(id).orElseThrow(() -> new NotFoundException("Item " + id + " not found."));
		}

		private void requireNameFree(Category category, String name) {
			if (items.existsByCategoryAndNameIgnoreCase(category, name.trim())) {
				throw new ConflictException(category.getName() + " already has an item called \"" + name.trim() + "\".");
			}
		}

	}

	/** Categories and storage rooms: the lists items and stock are organised by. */
	@Service
	public static class CatalogService {

		private final CategoryRepository categories;

		private final StorageLocationRepository locations;

		private final ItemRepository items;

		private final StockLevelRepository stock;

		private final InventoryTransactionRepository transactions;

		private final PlannedItemRepository planned;

		public CatalogService(CategoryRepository categories, StorageLocationRepository locations, ItemRepository items,
				StockLevelRepository stock, InventoryTransactionRepository transactions, PlannedItemRepository planned) {
			this.categories = categories;
			this.locations = locations;
			this.items = items;
			this.stock = stock;
			this.transactions = transactions;
			this.planned = planned;
		}

		// ---- Categories ----

		@Transactional(readOnly = true)
		public List<CategoryResponse> categories() {
			return categories.findAllByOrderByNameAsc().stream()
					.map(category -> new CategoryResponse(category.getId(), category.getName(), items.countByCategory(category)))
					.toList();
		}

		@Transactional
		public CategoryResponse createCategory(CategoryRequest request) {
			requireCategoryNameFree(request.name());
			Category category = categories.save(new Category(request.name()));
			return new CategoryResponse(category.getId(), category.getName(), 0);
		}

		@Transactional
		public CategoryResponse renameCategory(Long id, CategoryRequest request) {
			Category category = findCategory(id);
			if (!category.getName().equalsIgnoreCase(request.name().trim())) {
				requireCategoryNameFree(request.name());
			}
			category.rename(request.name());
			return new CategoryResponse(category.getId(), category.getName(), items.countByCategory(category));
		}

		@Transactional
		public void deleteCategory(Long id) {
			Category category = findCategory(id);
			ActivityLog.about(category.getName());
			if (items.existsByCategory(category)) {
				throw new ConflictException("Move or delete the items in " + category.getName() + " first.");
			}
			categories.delete(category);
		}

		public Category findCategory(Long id) {
			return categories.findById(id).orElseThrow(() -> new NotFoundException("Category " + id + " not found."));
		}

		private void requireCategoryNameFree(String name) {
			if (categories.existsByNameIgnoreCase(name.trim())) {
				throw new ConflictException("A category called \"" + name.trim() + "\" already exists.");
			}
		}

		// ---- Storage locations ----

		@Transactional(readOnly = true)
		public List<LocationResponse> locations() {
			return locations.findAllByOrderByBuildingAscRoomAsc().stream().map(this::describe).toList();
		}

		@Transactional
		public LocationResponse createLocation(LocationRequest request) {
			requireRoomFree(request);
			return describe(locations.save(new StorageLocation(request)));
		}

		@Transactional
		public LocationResponse updateLocation(Long id, LocationRequest request) {
			StorageLocation location = findLocation(id);
			boolean sameRoom = location.getBuilding().equalsIgnoreCase(request.building().trim())
					&& location.getRoom().equalsIgnoreCase(request.room().trim());
			if (!sameRoom) {
				requireRoomFree(request);
			}
			location.update(request);
			return describe(location);
		}

		/** A room can only go if it never held stock: its history would otherwise point at nothing. */
		@Transactional
		public void deleteLocation(Long id) {
			StorageLocation location = findLocation(id);
			ActivityLog.about(location.label());
			if (transactions.existsByLocation(location) || planned.existsByLocation(location)) {
				throw new ConflictException(location.label() + " has stock history, so it can't be deleted.");
			}
			stock.deleteAll(stock.findByLocation(location));
			locations.delete(location);
		}

		public StorageLocation findLocation(Long id) {
			return locations.findById(id).orElseThrow(() -> new NotFoundException("Storage location " + id + " not found."));
		}

		private LocationResponse describe(StorageLocation location) {
			long units = stock.findByLocation(location).stream().mapToLong(StockLevel::getQuantityOnHand).sum();
			return new LocationResponse(location.getId(), location.getBuilding(), location.getRoom(),
					location.getDescription(), location.label(), units,
					transactions.existsByLocation(location) || planned.existsByLocation(location));
		}

		private void requireRoomFree(LocationRequest request) {
			if (locations.existsByBuildingIgnoreCaseAndRoomIgnoreCase(request.building().trim(), request.room().trim())) {
				throw new ConflictException(request.building().trim() + " " + request.room().trim() + " already exists.");
			}
		}

	}

	/**
	 * Every change to a stock count goes through here, and each one writes an InventoryTransaction,
	 * so the history always explains the current numbers.
	 */
	@Service
	public static class StockService {

		private final StockLevelRepository stock;

		private final InventoryTransactionRepository transactions;

		private final ItemService itemService;

		private final CatalogService catalog;

		private final AdminRepository admins;

		public StockService(StockLevelRepository stock, InventoryTransactionRepository transactions, ItemService itemService,
				CatalogService catalog, AdminRepository admins) {
			this.stock = stock;
			this.transactions = transactions;
			this.itemService = itemService;
			this.catalog = catalog;
			this.admins = admins;
		}

		/** Adds an item and, if given, its first stock in a room: both saved, or neither. */
		@Transactional
		public ItemResponse createWithStock(ItemDetails details, Long adminId) {
			ItemResponse created = itemService.create(details);
			Integer quantity = details.startingQuantity();
			if (quantity == null || quantity == 0) {
				return created;
			}
			if (details.startingLocationId() == null) {
				throw new ConflictException("Choose the room the " + quantity + " are in.");
			}
			return adjust(new StockAdjustment(created.id(), details.startingLocationId(), AdjustmentType.ADD, quantity, "Starting stock"),
					adminId);
		}

		@Transactional
		public ItemResponse adjust(StockAdjustment adjustment, Long adminId) {
			if (adjustment.type() == AdjustmentType.MOVE) {
				return move(adjustment, adminId);
			}
			Item item = itemService.find(adjustment.itemId());
			if (item.isArchived()) {
				throw new ConflictException("Restore " + item.getName() + " before changing its stock.");
			}
			StorageLocation location = catalog.findLocation(adjustment.locationId());
			StockLevel level = stock.findByItemAndLocation(item, location)
					.orElseGet(() -> stock.save(new StockLevel(item, location)));

			int current = level.getQuantityOnHand();
			int quantity = adjustment.quantity();
			int delta = switch (adjustment.type()) {
				case ADD -> quantity;
				case REMOVE -> -quantity;
				case SET -> quantity - current;
				case MOVE -> throw new IllegalStateException("handled by move()");
			};
			if (adjustment.type() != AdjustmentType.SET && quantity == 0) {
				throw new ConflictException("Enter how many to " + (adjustment.type() == AdjustmentType.ADD ? "add." : "remove."));
			}
			if (delta == 0) {
				throw new ConflictException(location.label() + " already has " + current + ". Nothing changed.");
			}
			if (current + delta < 0) {
				throw new ConflictException("There are only " + current + " in " + location.label() + ".");
			}

			TransactionReason reason = switch (adjustment.type()) {
				case ADD -> TransactionReason.RESTOCK;
				case REMOVE -> TransactionReason.REMOVAL;
				case SET -> TransactionReason.ADJUSTMENT;
				case MOVE -> TransactionReason.MOVE;
			};
			level.change(delta);
			// getReferenceById gives a stand-in for the admin without loading them: only their id is needed.
			transactions.save(new InventoryTransaction(level, delta, reason, adjustment.note(), admins.getReferenceById(adminId)));
			return itemService.describe(item);
		}

		/** Moves stock from one room to another: two transactions (out, in), so each room's history adds up. */
		private ItemResponse move(StockAdjustment move, Long adminId) {
			Item item = itemService.find(move.itemId());
			if (item.isArchived()) {
				throw new ConflictException("Restore " + item.getName() + " before changing its stock.");
			}
			if (move.toLocationId() == null || move.toLocationId().equals(move.locationId())) {
				throw new ConflictException("Choose a different room to move them to.");
			}
			if (move.quantity() == 0) {
				throw new ConflictException("Enter how many to move.");
			}
			StorageLocation from = catalog.findLocation(move.locationId());
			StorageLocation to = catalog.findLocation(move.toLocationId());
			StockLevel source = stock.findByItemAndLocation(item, from)
					.filter(level -> level.getQuantityOnHand() >= move.quantity())
					.orElseThrow(() -> new ConflictException("There are only " + stock.findByItemAndLocation(item, from)
							.map(StockLevel::getQuantityOnHand).orElse(0) + " in " + from.label() + "."));
			StockLevel target = stock.findByItemAndLocation(item, to).orElseGet(() -> stock.save(new StockLevel(item, to)));
			String note = move.note() == null || move.note().isBlank() ? "" : ": " + move.note().strip();
			source.change(-move.quantity());
			target.change(move.quantity());
			transactions.save(new InventoryTransaction(source, -move.quantity(), TransactionReason.MOVE, "To " + to.label() + note,
					admins.getReferenceById(adminId)));
			transactions.save(new InventoryTransaction(target, move.quantity(), TransactionReason.MOVE, "From " + from.label() + note,
					admins.getReferenceById(adminId)));
			return itemService.describe(item);
		}

		/** A completed deployment used this many from this room. Recorded against the task (named in the note) and student. */
		@Transactional
		public void deductForTask(Item item, StorageLocation location, int quantity, Long taskId, String taskTitle, Student student) {
			StockLevel level = stock.findByItemAndLocation(item, location)
					.orElseThrow(() -> new ConflictException("There are no " + item.getName() + " in " + location.label() + "."));
			if (level.getQuantityOnHand() < quantity) {
				throw new ConflictException("Only " + level.getQuantityOnHand() + " " + item.getName() + " are recorded in "
						+ location.label() + ", not " + quantity + ". Ask an admin to correct the count first.");
			}
			level.change(-quantity);
			transactions.save(InventoryTransaction.forTask(level, -quantity, taskId, taskTitle, student));
		}

		@Transactional(readOnly = true)
		public List<TransactionResponse> history(Long itemId, int limit) {
			PageRequest page = PageRequest.of(0, Math.clamp(limit, 1, 500));
			List<InventoryTransaction> found = itemId == null ? transactions.findLatest(page)
					: transactions.findLatestForItem(itemId, page);
			return found.stream().map(TransactionResponse::from).toList();
		}

	}

	/**
	 * The items tasks plan to use. Planning reserves them (available = on hand - reserved); completing
	 * the task deducts what was really used, and anything short becomes a backorder.
	 */
	@Service
	public static class ReservationService {

		private final PlannedItemRepository planned;

		private final ItemService itemService;

		private final CatalogService catalog;

		private final StockLevelRepository stock;

		private final StockService stockService;

		public ReservationService(PlannedItemRepository planned, ItemService itemService, CatalogService catalog,
				StockLevelRepository stock, StockService stockService) {
			this.planned = planned;
			this.itemService = itemService;
			this.catalog = catalog;
			this.stock = stock;
			this.stockService = stockService;
		}

		/**
		 * Replaces a task's reserved items with these lines. Returns warnings (not errors) for lines
		 * there isn't enough available stock for: the task can still go ahead, stock may arrive in time.
		 */
		@Transactional
		public List<String> reserve(Long taskId, List<PlannedLine> lines) {
			planned.findByTask(taskId).stream().filter(p -> p.getStatus() == PlannedItemStatus.RESERVED).forEach(planned::delete);
			planned.flush();
			// "itemId:locationId" → how many are already reserved there; updated as this task's lines are added,
			// so two lines for the same item and room are checked together.
			Map<String, Integer> reservedAt = planned.findByStatusWithDetails(PlannedItemStatus.RESERVED).stream()
					.collect(Collectors.groupingBy(p -> key(p.getItem(), p.getLocation()),
							Collectors.summingInt(PlannedItem::getQuantityPlanned)));
			List<String> warnings = new ArrayList<>();
			for (PlannedLine line : lines) {
				Item item = itemService.find(line.itemId());
				if (item.isArchived()) {
					throw new ConflictException(item.getName() + " is archived; restore it before planning it for a task.");
				}
				StorageLocation location = catalog.findLocation(line.locationId());
				int inRoom = stock.findByItemAndLocationNoLock(item, location).map(StockLevel::getQuantityOnHand).orElse(0);
				int available = inRoom - reservedAt.getOrDefault(key(item, location), 0);
				if (available < line.quantity()) {
					warnings.add("Only " + Math.max(available, 0) + " " + item.getName() + " available in " + location.label()
							+ " (" + line.quantity() + " planned).");
				}
				planned.save(new PlannedItem(taskId, item, location, line.quantity()));
				reservedAt.merge(key(item, location), line.quantity(), Integer::sum);
			}
			return warnings;
		}

		private static String key(Item item, StorageLocation location) {
			return item.getId() + ":" + location.getId();
		}

		/** The task won't happen (cancelled, not completed, or a follow-up took over): free its items. */
		@Transactional
		public void release(Long taskId) {
			planned.findByTask(taskId).stream()
					.filter(p -> p.getStatus() == PlannedItemStatus.RESERVED || p.getStatus() == PlannedItemStatus.BACKORDERED)
					.forEach(PlannedItem::release);
		}

		/**
		 * The task was completed: deduct what was used from each room (recorded against the task and the
		 * student; the stock history names the task by its title) and mark each line fulfilled or
		 * backordered. Returns how many lines are backordered.
		 */
		@Transactional
		public int fulfil(Long taskId, String taskTitle, Map<Long, Integer> usedByPlannedItem, Student student) {
			int backordered = 0;
			for (PlannedItem line : planned.findByTask(taskId)) {
				if (line.getStatus() != PlannedItemStatus.RESERVED) {
					continue;
				}
				int used = usedByPlannedItem.getOrDefault(line.getId(), line.getQuantityPlanned());
				if (used < 0 || used > line.getQuantityPlanned()) {
					throw new ConflictException("Used for " + line.getItem().getName() + " must be between 0 and "
							+ line.getQuantityPlanned() + ".");
				}
				if (used > 0) {
					stockService.deductForTask(line.getItem(), line.getLocation(), used, taskId, taskTitle, student);
				}
				line.fulfil(used);
				if (line.getStatus() == PlannedItemStatus.BACKORDERED) {
					backordered++;
				}
			}
			return backordered;
		}

		@Transactional(readOnly = true)
		public List<PlannedItemResponse> forTask(Long taskId) {
			return planned.findByTask(taskId).stream().map(PlannedItemResponse::from).toList();
		}

		@Transactional(readOnly = true)
		public Map<Long, List<PlannedItemResponse>> forTasks(Collection<Long> taskIds) {
			if (taskIds.isEmpty()) {
				return Map.of();
			}
			return planned.findByTasks(taskIds).stream().collect(Collectors.groupingBy(PlannedItem::getTaskId,
					Collectors.mapping(PlannedItemResponse::from, Collectors.toList())));
		}

		@Transactional(readOnly = true)
		public List<BackorderResponse> backorders() {
			Map<Long, Integer> available = itemService.list().stream()
					.collect(Collectors.toMap(ItemResponse::id, ItemResponse::available));
			return planned.findByStatusWithDetails(PlannedItemStatus.BACKORDERED).stream()
					.map(p -> new BackorderResponse(p.getId(), p.getTaskId(), p.getItem().getId(), p.getItem().getName(),
							p.getLocation().getId(), p.getLocation().label(), p.missing(),
							available.getOrDefault(p.getItem().getId(), 0)))
					.toList();
		}

		/** The backordered lines of a task, as lines for its follow-up deployment. */
		@Transactional(readOnly = true)
		public List<PlannedLine> backorderedLines(Long taskId) {
			List<PlannedLine> lines = planned.findByTask(taskId).stream()
					.filter(p -> p.getStatus() == PlannedItemStatus.BACKORDERED)
					.map(p -> new PlannedLine(p.getItem().getId(), p.getLocation().getId(), p.missing()))
					.toList();
			if (lines.isEmpty()) {
				throw new NotFoundException("This task has no backordered items.");
			}
			return lines;
		}

		/** A follow-up deployment took over the backorder: it's no longer owed by the original task. */
		@Transactional
		public void resolveBackorders(Long taskId) {
			planned.findByTask(taskId).stream().filter(p -> p.getStatus() == PlannedItemStatus.BACKORDERED)
					.forEach(PlannedItem::release);
		}

	}

}
