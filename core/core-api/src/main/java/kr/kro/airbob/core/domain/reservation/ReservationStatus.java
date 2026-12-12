package kr.kro.airbob.core.domain.reservation;

import java.util.Set;

public enum ReservationStatus {

	PAYMENT_PENDING,
	PAYMENT_PROCESSING,
	CONFIRMED,
	CANCELLATION_PENDING,
	CANCELLED,
	CANCELLATION_FAILED,
	EXPIRED;

	private static final Set<ReservationStatus> REVIEWABLE_STATUSES = Set.of(
		CONFIRMED,
		CANCELLATION_FAILED);

	// 결제가 끝나고 숙박이 살아 있는 유효 예약
	private static final Set<ReservationStatus> ACTIVE_STATUSES = Set.of(
		CONFIRMED,
		CANCELLATION_PENDING,
		CANCELLATION_FAILED);

	public boolean isActiveReservation() {
		return ACTIVE_STATUSES.contains(this);
	}

	public static Set<ReservationStatus> activeStatuses() {
		return ACTIVE_STATUSES;
	}

	public boolean isReviewableReservation() {
		return REVIEWABLE_STATUSES.contains(this);
	}

	public static Set<ReservationStatus> reviewableStatuses() {
		return REVIEWABLE_STATUSES;
	}

	public boolean hasConfirmedPayment() {
		return this == CONFIRMED
			|| this == CANCELLATION_PENDING
			|| this == CANCELLATION_FAILED
			|| this == CANCELLED;
	}

}
