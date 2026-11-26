package com.isandt.backend.util;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.isandt.backend.dto.TaskDtos.SupplyResponse;
import com.isandt.backend.util.Utils.TaskText;

import static org.assertj.core.api.Assertions.assertThat;

class TaskTextTest {

	@Test
	void employeeLeavesOutWhatWasntGiven() {
		assertThat(TaskText.employee("Pat Doe", null, "216-555-0100")).isEqualTo("Pat Doe, 216-555-0100");
		assertThat(TaskText.employee(null, " ", null)).isNull();
	}

	@Test
	void suppliesShowQuantitiesOverOne() {
		assertThat(TaskText.supplies(List.of(new SupplyResponse("Dual Monitors", 2), new SupplyResponse("Webcam", 1))))
			.isEqualTo("2 × Dual Monitors, Webcam");
		assertThat(TaskText.supplies(List.of())).isNull();
	}

}
