package kr.kro.airbob.core.domain.reservation;

import java.time.Instant;

/**
 * 게스트 예약 상세
 * 상태와 결제 가능 여부는 serverTime 기준
 * 전체 주소(도로명·상세 주소·우편번호)와 좌표는 유효 예약에만 공개, 그 밖에는 요약 주소만
 */
public record GuestReservationDetail(
	GuestReservationDetailProjection detail,
	ReservationStatus status,
	boolean paymentAllowed,
	boolean canWriteReview,
	boolean fullAddressVisible,
	Instant serverTime) {

	public static GuestReservationDetail of(
		GuestReservationDetailProjection detail, boolean canWriteReview, Instant serverTime) {
		ReservationStatus status = Reservation.effectiveStatus(detail.status(), detail.expiresAt(), serverTime);
		return new GuestReservationDetail(
			detail,
			status,
			Reservation.isPaymentAllowedAt(detail.status(), detail.totalPrice(), detail.expiresAt(), serverTime),
			canWriteReview,
			status.isActiveReservation(),
			serverTime);
	}
}
