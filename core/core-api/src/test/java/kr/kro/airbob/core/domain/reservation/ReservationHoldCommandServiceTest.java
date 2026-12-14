package kr.kro.airbob.core.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.coupon.CouponUsageManager;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.policy.ReservationPaymentAttemptPolicy;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryBatchWriter;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("예약 보유 명령 서비스 테스트")
class ReservationHoldCommandServiceTest {

	private static final long MEMBER_ID = 7L;
	private static final Instant NOW = Instant.parse("2026-08-25T03:00:00Z");

	@Mock
	private ReservationRepository reservationRepository;
	@Mock
	private ReservationHistoryRepository historyRepository;
	@Mock
	private CouponUsageManager couponUsageManager;
	@Mock
	private ReservationInventoryManager inventoryManager;

	private ReservationHoldCommandService service;

	@BeforeEach
	void setUp() {
		service = new ReservationHoldCommandService(
			new ReservationReader(reservationRepository),
			new ReservationHistoryWriter(historyRepository, mock(ReservationHistoryBatchWriter.class)),
			couponUsageManager,
			new ReservationPaymentAttemptPolicy(Duration.ofSeconds(90)),
			inventoryManager,
			Clock.fixed(NOW, ZoneOffset.UTC));
	}

	@Test
	@DisplayName("PAYMENT_PENDING 보유를 해제하면 만료·쿠폰 복원·이력을 한 번만 적용한다")
	void releasesPendingHoldOnce() {
		Reservation reservation = reservation(ReservationStatus.PAYMENT_PENDING, NOW.plusSeconds(900), true);
		givenLocked(reservation);

		var response = ReservationResponseDto.HoldRelease
			.from(service.releaseHold(reservation.getReservationUid().toString(), MEMBER_ID));

		assertThat(response.status()).isEqualTo(ReservationStatus.EXPIRED);
		assertThat(response.releasedNow()).isTrue();
		assertThat(response.serverTime()).isEqualTo(NOW);
		then(inventoryManager).should().releaseHeldIfOwned(
			reservation.getAccommodation().getId(),
			reservation.getCheckInDate(),
			reservation.getCheckOutDate(),
			reservation.getId());
		then(couponUsageManager).should().restore(reservation.getId());
		then(historyRepository).should().save(any(ReservationHistory.class));
	}

	@Test
	@DisplayName("이미 EXPIRED인 보유 해제 재호출은 부수 효과 없이 성공한다")
	void replaysExpiredReleaseWithoutSideEffects() {
		Reservation reservation = reservation(ReservationStatus.EXPIRED, NOW.minusSeconds(1), true);
		givenLocked(reservation);

		var response = ReservationResponseDto.HoldRelease
			.from(service.releaseHold(reservation.getReservationUid().toString(), MEMBER_ID));

		assertThat(response.releasedNow()).isFalse();
		then(inventoryManager).shouldHaveNoInteractions();
		then(couponUsageManager).shouldHaveNoInteractions();
		then(historyRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("결제 대기나 만료가 아닌 예약은 R021로 거절한다")
	void rejectsReleaseFromOtherState() {
		Reservation reservation = reservation(ReservationStatus.CONFIRMED, NOW.plusSeconds(900), true);
		givenLocked(reservation);

		assertThatThrownBy(() -> ReservationResponseDto.HoldRelease
			.from(service.releaseHold(reservation.getReservationUid().toString(), MEMBER_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_HOLD_RELEASE_NOT_ALLOWED));
		then(couponUsageManager).shouldHaveNoInteractions();
		then(historyRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("존재하지 않거나 다른 게스트의 예약은 동일한 R001로 응답한다")
	void hidesReservationOwnership() {
		UUID reservationUid = UUID.randomUUID();
		given(reservationRepository.findByReservationUidAndGuestIdWithLock(reservationUid, MEMBER_ID))
			.willReturn(Optional.empty());

		assertThatThrownBy(
			() -> ReservationResponseDto.HoldRelease.from(service.releaseHold(reservationUid.toString(), MEMBER_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));
	}

	@Test
	@DisplayName("남은 시간이 정확히 90초인 유료 예약은 토큰을 발급한다")
	void issuesAttemptAtMinimumBoundary() {
		Reservation reservation = reservation(
			ReservationStatus.PAYMENT_PENDING, NOW.plusSeconds(90), true);
		givenLocked(reservation);

		var response = ReservationResponseDto.PaymentAttemptReady.from(service.beginPaymentAttempt(
			reservation.getReservationUid().toString(), MEMBER_ID));

		assertThat(response.paymentAttemptId()).isNotNull();
		assertThat(response.paymentAttemptId()).isEqualTo(reservation.getPaymentAttemptUid());
		assertThat(response.orderId()).isEqualTo(reservation.getReservationUid().toString());
		assertThat(response.amount()).isEqualTo(100_000L);
		assertThat(response.currency()).isEqualTo("KRW");
		assertThat(response.holdExpiresAt()).isEqualTo(NOW.plusSeconds(90));
		assertThat(response.remainingSeconds()).isEqualTo(90);
		assertThat(reservation.getExpiresAt()).isEqualTo(NOW.plusSeconds(90));
	}

	@Test
	@DisplayName("남은 시간이 90초보다 짧으면 최초 토큰 발급을 R022로 거절한다")
	void rejectsLateFirstAttempt() {
		Reservation reservation = reservation(
			ReservationStatus.PAYMENT_PENDING, NOW.plusSeconds(90).minusNanos(1), true);
		givenLocked(reservation);

		assertThatThrownBy(() -> ReservationResponseDto.PaymentAttemptReady.from(service.beginPaymentAttempt(
			reservation.getReservationUid().toString(), MEMBER_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_PAYMENT_ATTEMPT_TOO_LATE));
		assertThat(reservation.getPaymentAttemptUid()).isNull();
	}

	@Test
	@DisplayName("발급된 미소비 토큰은 만료 직전까지 동일 값으로 재응답한다")
	void replaysExistingUnconsumedAttempt() {
		Reservation reservation = reservation(
			ReservationStatus.PAYMENT_PENDING, NOW.plusNanos(1), true);
		UUID existingAttempt = UUID.randomUUID();
		reservation.issuePaymentAttempt(existingAttempt, NOW.minusSeconds(30));
		givenLocked(reservation);

		var response = ReservationResponseDto.PaymentAttemptReady.from(service.beginPaymentAttempt(
			reservation.getReservationUid().toString(), MEMBER_ID));

		assertThat(response.paymentAttemptId()).isEqualTo(existingAttempt);
		assertThat(reservation.getPaymentAttemptStartedAt()).isEqualTo(NOW.minusSeconds(30));
	}

	@Test
	@DisplayName("소비된 토큰과 토큰 발급 대상이 아닌 예약은 새 결제 시도를 발급하지 않는다")
	void rejectsConsumedOrIneligibleAttempt() {
		Reservation consumed = reservation(
			ReservationStatus.PAYMENT_PENDING, NOW.plusSeconds(900), true);
		UUID attemptId = UUID.randomUUID();
		consumed.issuePaymentAttempt(attemptId, NOW.minusSeconds(5));
		consumed.consumePaymentAttempt(attemptId, NOW.minusSeconds(4));
		givenLocked(consumed);

		assertThatThrownBy(() -> ReservationResponseDto.PaymentAttemptReady.from(service.beginPaymentAttempt(
			consumed.getReservationUid().toString(), MEMBER_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED));

		Reservation ineligible = reservation(
			ReservationStatus.PAYMENT_PENDING, NOW.plusSeconds(900), false);
		givenLocked(ineligible);
		assertThatThrownBy(() -> ReservationResponseDto.PaymentAttemptReady.from(service.beginPaymentAttempt(
			ineligible.getReservationUid().toString(), MEMBER_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_PAYMENT_ATTEMPT_NOT_ALLOWED));
	}

	private void givenLocked(Reservation reservation) {
		given(reservationRepository.findByReservationUidAndGuestIdWithLock(
			reservation.getReservationUid(), MEMBER_ID)).willReturn(Optional.of(reservation));
	}

	private Reservation reservation(
		ReservationStatus status,
		Instant expiresAt,
		boolean paymentAttemptRequired) {
		return Reservation.builder()
			.id(41L)
			.reservationUid(UUID.randomUUID())
			.accommodation(Accommodation.builder().id(17L).build())
			.guest(Member.builder().id(MEMBER_ID).build())
			.checkInDate(java.time.LocalDate.of(2026, 9, 1))
			.checkOutDate(java.time.LocalDate.of(2026, 9, 2))
			.totalPrice(100_000L)
			.currency("KRW")
			.status(status)
			.expiresAt(expiresAt)
			.paymentAttemptRequired(paymentAttemptRequired)
			.build();
	}
}
