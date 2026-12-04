package com.isandt.backend.dto;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.isandt.backend.dto.InventoryDtos.ItemDetails;
import com.isandt.backend.dto.InventoryDtos.ItemResponse;
import com.isandt.backend.dto.InventoryDtos.LocationRequest;
import com.isandt.backend.entity.Category;
import com.isandt.backend.entity.Item;
import com.isandt.backend.entity.StockLevel;
import com.isandt.backend.entity.StorageLocation;

import static org.assertj.core.api.Assertions.assertThat;

class ItemResponseTest {

	private final Item monitor = new Item(new Category("Monitors"),
			new ItemDetails(1L, "Dell P2422H", "Dell", "P2422H", 5, Map.of("Size", "24 in", " ", "ignored")));

	@Test
	void totalsAddUpAcrossRoomsAndLowStockUsesTheTotal() {
		StockLevel first = new StockLevel(monitor, new StorageLocation(new LocationRequest("RT", "1408", null)));
		first.change(3);
		StockLevel second = new StockLevel(monitor, new StorageLocation(new LocationRequest("BU", "201", null)));
		second.change(2);

		ItemResponse response = ItemResponse.from(monitor, List.of(first, second), 0, false);

		assertThat(response.onHand()).isEqualTo(5);
		assertThat(response.lowStock()).isTrue();
		assertThat(response.stock()).hasSize(2);
	}

	@Test
	void blankExtraFieldsAreDropped() {
		assertThat(monitor.getAttributes()).containsExactly(Map.entry("Size", "24 in"));
	}

}
