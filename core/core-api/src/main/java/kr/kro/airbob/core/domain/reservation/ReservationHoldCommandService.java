package kr.kro.airbob.core.domain.reservation;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.CouponUsageManager;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.ReservationPaymentAttemptPolicy;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.history.ChangeType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ReservationHoldCommandService {

	private static final String HOLD_RELEASE_REASON = "게스트가 결제 대기 예약 보유 해제";

	private final ReservationReader reservationReader;
	private final ReservationHistoryWriter reservationHistoryWriter;
	private final CouponUsageManager couponUsageManager;
	private final ReservationPaymentAttemptPolicy paymentAttemptPolicy;
	private final ReservationInventoryManager inventoryManager;
	private final Clock clock;

	@Transactional
	public ReservationHoldRelease releaseHold(String reservationUid, Long memberId) {
		Reservation reservation = findGuestReservationForUpdate(reservationUid, memberId);
		Instant serverTime = clock.instant();

		if (reservation.getStatus() == ReservationStatus.EXPIRED) {
			return ReservationHoldRelease.of(reservation, false, serverTime);
		}
		if (reservation.getStatus() != ReservationStatus.PAYMENT_PENDING) {
			throw new CoreException(ErrorType.RESERVATION_HOLD_RELEASE_NOT_ALLOWED);
		}

		inventoryManager.releaseHeldIfOwned(
			reservation.getAccommodation().getId(),
			reservation.getCheckInDate(),
			reservation.getCheckOutDate(),
			reservation.getId());
		reservation.expire();
		couponUsageManager.restore(reservation.getId());
		reservationHistoryWriter.record(reservation, ChangeType.STATUS_CHANGE, HOLD_RELEASE_REASON);
		return ReservationHoldRelease.of(reservation, true, serverTime);
	}

	@Transactional
	public ReservationPaymentAttempt beginPaymentAttempt(
		String reservationUid,
		Long memberId) {
		Reservation reservation = findGuestReservationForUpdate(reservationUid, memberId);
		validateAttemptIssuanceState(reservation);
		Instant serverTime = clock.instant();

		if (reservation.getPaymentAttemptUid() == null) {
			paymentAttemptPolicy.validateFirstIssue(serverTime, reservation.getExpiresAt());
			reservation.issuePaymentAttempt(UUID.randomUUID(), serverTime);
		} else {
			if (reservation.getPaymentAttemptConsumedAt() != null) {
				throw new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED);
			}
			paymentAttemptPolicy.validateReplay(serverTime, reservation.getExpiresAt());
		}

		return ReservationPaymentAttempt.of(
			reservation,
			paymentAttemptPolicy.remainingSeconds(serverTime, reservation.getExpiresAt()),
			serverTime);
	}

	private Reservation findGuestReservationForUpdate(String reservationUid, Long memberId) {
		UUID parsedUid;
		try {
			parsedUid = UUID.fromString(reservationUid);
		} catch (IllegalArgumentException | NullPointerException exception) {
			throw new CoreException(ErrorType.RESERVATION_NOT_FOUND);
		}
		return reservationReader.readGuestOwnedForUpdate(parsedUid, memberId);
	}

	private void validateAttemptIssuanceState(Reservation reservation) {
		if (!reservation.isPaymentAttemptRequired()
			|| !reservation.requiresPayment()
			|| reservation.getStatus() != ReservationStatus.PAYMENT_PENDING) {
			throw new CoreException(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED);
		}
	}
}
