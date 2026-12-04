package com.isandt.backend.dto;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.isandt.backend.entity.InventoryTransaction.AdjustmentType;
import com.isandt.backend.entity.InventoryTransaction.TransactionReason;
import com.isandt.backend.entity.InventoryTransaction;
import com.isandt.backend.entity.Item.TrackingType;
import com.isandt.backend.entity.Item;
import com.isandt.backend.entity.PlannedItem.PlannedItemStatus;
import com.isandt.backend.entity.PlannedItem;
import com.isandt.backend.entity.StockLevel;

/**
 * Request and response shapes for inventory: what the endpoints read from JSON and send back.
 */
public final class InventoryDtos {

	private InventoryDtos() {
	}

	/** Items a completed deployment still owes the employee, and whether they're in stock again. */
	public record BackorderResponse(Long plannedItemId, Long taskId, Long itemId, String itemName, Long locationId,
			String locationLabel, int missing, int availableNow) {
	}

	public record CategoryRequest(@NotBlank @Size(max = 100) String name) {
	}

	/** itemCount lets the admin portal explain why a category can't be deleted yet. */
	public record CategoryResponse(Long id, String name, long itemCount) {
	}

	/**
	 * An item as an admin types it, when adding or editing. When adding, startingQuantity and
	 * startingLocationId optionally put its first stock in a room in the same step (editing ignores
	 * them; stock is then changed with a StockAdjustment).
	 */
	public record ItemDetails(
			@NotNull Long categoryId,
			@NotBlank @Size(max = 200) String name,
			@Size(max = 100) String manufacturer,
			@Size(max = 100) String model,
			@Min(0) @Max(100000) int lowStockThreshold,
			Map<String, String> attributes,
			Long startingLocationId,
			@Min(0) @Max(100000) Integer startingQuantity) {

		/** Without starting stock. */
		public ItemDetails(Long categoryId, String name, String manufacturer, String model, int lowStockThreshold,
				Map<String, String> attributes) {
			this(categoryId, name, manufacturer, model, lowStockThreshold, attributes, null, null);
		}

	}

	/**
	 * An item with its stock: on hand per room and in total. reserved is what planned deployments have
	 * set aside; available = onHand - reserved. lowStock means the
	 * total on hand is at or below the item's threshold. hasHistory: stock moved or a task used it, so it
	 * can only be archived, not deleted.
	 */
	public record ItemResponse(Long id, Long categoryId, String categoryName, String name, String manufacturer,
			String model, TrackingType trackingType, int lowStockThreshold, Map<String, String> attributes,
			boolean archived, int onHand, int reserved, int available, boolean lowStock, List<StockAtLocation> stock,
			boolean hasHistory) {

		public record StockAtLocation(Long locationId, String label, int quantity) {
		}

		public static ItemResponse from(Item item, List<StockLevel> levels, int reserved, boolean hasHistory) {
			int onHand = levels.stream().mapToInt(StockLevel::getQuantityOnHand).sum();
			List<StockAtLocation> stock = levels.stream()
					.filter(level -> level.getQuantityOnHand() > 0)
					.map(level -> new StockAtLocation(level.getLocation().getId(), level.getLocation().label(),
							level.getQuantityOnHand()))
					.toList();
			return new ItemResponse(item.getId(), item.getCategory().getId(), item.getCategory().getName(), item.getName(),
					item.getManufacturer(), item.getModel(), item.getTrackingType(), item.getLowStockThreshold(),
					item.getAttributes(), item.isArchived(), onHand, reserved, onHand - reserved,
					onHand <= item.getLowStockThreshold(), stock, hasHistory);
		}

	}

	public record LocationRequest(
			@NotBlank @Size(max = 100) String building,
			@NotBlank @Size(max = 50) String room,
			@Size(max = 255) String description) {
	}

	/**
	 * unitsStored: everything currently in this room, all items together. hasHistory: stock moved in or
	 * out, or a task planned items from here, so it can't be deleted.
	 */
	public record LocationResponse(Long id, String building, String room, String description, String label,
			long unitsStored, boolean hasHistory) {
	}

	/** A planned item as the API sends it. quantityUsed is null until the task is completed. */
	public record PlannedItemResponse(Long id, Long itemId, String itemName, Long locationId, String locationLabel,
			int quantityPlanned, Integer quantityUsed, PlannedItemStatus status) {

		public static PlannedItemResponse from(PlannedItem planned) {
			return new PlannedItemResponse(planned.getId(), planned.getItem().getId(), planned.getItem().getName(),
					planned.getLocation().getId(), planned.getLocation().label(), planned.getQuantityPlanned(),
					planned.getQuantityUsed(), planned.getStatus());
		}

	}

	/** One line of a task's planned items, as an admin enters it: this many of this item, from this room. */
	public record PlannedLine(@NotNull Long itemId, @NotNull Long locationId, @Min(1) @Max(1000) int quantity) {
	}

	/** One change to one item's stock in one room; a MOVE also names the room it goes to (toLocationId). */
	public record StockAdjustment(
			@NotNull Long itemId,
			@NotNull Long locationId,
			@NotNull AdjustmentType type,
			@Min(0) @Max(100000) int quantity,
			@Size(max = 500) String note,
			Long toLocationId) {

		public StockAdjustment(Long itemId, Long locationId, AdjustmentType type, int quantity, String note) {
			this(itemId, locationId, type, quantity, note, null);
		}

	}

	/** One line of stock history. byName: the admin who changed it, or the student whose deployment used it. */
	public record TransactionResponse(Long id, Long itemId, String itemName, String locationLabel, int delta,
			TransactionReason reason, String note, String byName, Instant occurredAt) {

		public static TransactionResponse from(InventoryTransaction transaction) {
			String by = transaction.getAdmin() != null
					? transaction.getAdmin().getFirstName() + " " + transaction.getAdmin().getLastName()
					: transaction.getStudent() != null
							? transaction.getStudent().getFirstName() + " " + transaction.getStudent().getLastName() : null;
			return new TransactionResponse(transaction.getId(), transaction.getItem().getId(),
					transaction.getItem().getName(), transaction.getLocation().label(), transaction.getDelta(),
					transaction.getReason(), transaction.getNote(), by, transaction.getOccurredAt());
		}

	}

}
