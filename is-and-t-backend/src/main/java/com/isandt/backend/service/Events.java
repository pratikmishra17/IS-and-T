package com.isandt.backend.service;

/**
 * Things that happened that other parts of the app react to. A service publishes one with
 * ApplicationEventPublisher and listeners (@EventListener) handle it in the same transaction.
 */
public final class Events {

	private Events() {
	}

	/**
	 * Published (an application event) when holidays are added. Weekly shifts don't apply on holidays,
	 * so TaskAvailabilityListener re-checks everyone's upcoming tasks.
	 */
	public record HolidaysAdded() {
	}

	/**
	 * Published (an application event) whenever a student's shifts change. Schedule services
	 * don't need to know who cares; TaskAvailabilityListener re-checks that student's tasks.
	 */
	public record ShiftsChanged(Long studentId) {
	}

	/** Published when a student is disabled or about to be removed, so their open tasks can be reassigned. */
	public record StudentUnavailable(Long studentId, String reason) {
	}

}
