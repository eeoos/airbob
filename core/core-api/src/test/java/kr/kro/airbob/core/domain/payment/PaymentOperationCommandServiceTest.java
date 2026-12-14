package kr.kro.airbob.core.domain.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.api.controller.v1.payment.request.PaymentRequestDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto.Accepted;
import kr.kro.airbob.core.api.controller.v1.payment.response.PaymentOperationResponseDto.Status;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.domain.payment.repository.PaymentOperationRepository;
import kr.kro.airbob.core.domain.reservation.Reservation;
import kr.kro.airbob.core.domain.reservation.ReservationHistoryWriter;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryInvariantViolationException;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.ReservationStatus;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryBatchWriter;
import kr.kro.airbob.core.domain.reservation.repository.ReservationHistoryRepository;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.messaging.outbox.application.OutboxWriter;

@ExtendWith(MockitoExtension.class)
class PaymentOperationCommandServiceTest {

	private static final UUID RESERVATION_UID = UUID.fromString("6df13da6-735a-4a4a-a8bc-3b8acbdac9bf");
	private static final UUID EXISTING_OPERATION_UID = UUID.fromString("6735cde3-c4c3-4f44-9a56-54cc2bf75baa");
	private static final UUID PAYMENT_ATTEMPT_ID = UUID.fromString("b72b0711-c957-44ee-a9ee-19aa2c6d93a5");
	private static final UUID WRONG_PAYMENT_ATTEMPT_ID = UUID.fromString("e5a039bd-af07-4f1c-9495-01d8090106f2");
	private static final Long ACCOMMODATION_ID = 20L;
	private static final Long GUEST_ID = 10L;
	private static final Instant NOW = Instant.parse("2026-08-14T01:00:00Z");
	private static final LocalDate CHECK_IN = LocalDate.of(2026, 8, 20);
	private static final LocalDate CHECK_OUT = LocalDate.of(2026, 8, 22);

	@Mock
	private ReservationRepository reservationRepository;
	@Mock
	private ReservationInventoryManager inventoryManager;
	@Mock
	private PaymentOperationRepository paymentOperationRepository;
	@Mock
	private ReservationHistoryRepository historyRepository;
	@Mock
	private OutboxWriter outboxWriter;

	private PaymentOperationCommandService service;
	private Accommodation accommodation;
	private Reservation pendingReservation;

	@BeforeEach
	void setUp() {
		service = new PaymentOperationCommandService(
			new ReservationReader(reservationRepository),
			inventoryManager,
			new PaymentOperationReader(paymentOperationRepository),
			new PaymentOperationWriter(paymentOperationRepository),
			new ReservationHistoryWriter(historyRepository, mock(ReservationHistoryBatchWriter.class)),
			outboxWriter,
			Clock.fixed(NOW, ZoneOffset.UTC));
		accommodation = Accommodation.builder().id(ACCOMMODATION_ID).build();
		pendingReservation = Reservation.builder()
			.id(1L)
			.reservationUid(RESERVATION_UID)
			.accommodation(accommodation)
			.guest(Member.builder().id(GUEST_ID).build())
			.checkInDate(CHECK_IN)
			.checkOutDate(CHECK_OUT)
			.totalPrice(100_000L)
			.status(ReservationStatus.PAYMENT_PENDING)
			.expiresAt(NOW.plusSeconds(60))
			.build();
		requirePaymentAttempt(pendingReservation);
	}

	@Test
	void ownerCreatesOperationAndCommandInOneTransaction() {
		givenReservationLocks(pendingReservation);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.empty());
		ArgumentCaptor<PaymentOperation> operationCaptor = ArgumentCaptor.forClass(PaymentOperation.class);
		ArgumentCaptor<PaymentOperationExecutionRequestedV1> eventCaptor = ArgumentCaptor
			.forClass(PaymentOperationExecutionRequestedV1.class);

		PaymentRequestDto.Confirm request = request();
		assertThat(request.paymentAttemptId()).isEqualTo(PAYMENT_ATTEMPT_ID);

		Accepted accepted = PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request.toConfirmation(), GUEST_ID));

		assertThat(accepted.status()).isEqualTo(Status.PENDING);
		assertThat(accepted.statusUrl()).isEqualTo("/api/v1/payment-operations/" + accepted.operationId());
		assertThat(pendingReservation.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PROCESSING);
		then(paymentOperationRepository).should().save(operationCaptor.capture());
		assertThat(operationCaptor.getValue().getOperationUid()).isEqualTo(accepted.operationId());
		then(outboxWriter).should().append(eventCaptor.capture());
		assertThat(eventCaptor.getValue()).isEqualTo(new PaymentOperationExecutionRequestedV1(
			accepted.operationId(), RESERVATION_UID, 1));
		assertThat(eventCaptor.getValue().partitionKey()).isEqualTo(RESERVATION_UID.toString());
		assertThat(eventCaptor.getValue().deduplicationKey())
			.isEqualTo("PAYMENT_EXECUTION:" + accepted.operationId() + ":1");
		InOrder lockOrder = org.mockito.Mockito.inOrder(reservationRepository, inventoryManager);
		then(reservationRepository).should(lockOrder).findByReservationUidWithLock(RESERVATION_UID);
		then(inventoryManager).should(lockOrder).transitionHeldToOccupied(
			ACCOMMODATION_ID, CHECK_IN, CHECK_OUT, pendingReservation.getId(), NOW);
	}

	@Test
	void firstOperationValidatesBeforeReplayLookupAndConsumesAttemptBeforePersistence() {
		pendingReservation = org.mockito.Mockito.spy(pendingReservation);
		givenReservationLocks(pendingReservation);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.empty());

		PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request(PAYMENT_ATTEMPT_ID).toConfirmation(), GUEST_ID));

		InOrder order = org.mockito.Mockito.inOrder(
			pendingReservation,
			inventoryManager,
			paymentOperationRepository,
			outboxWriter);
		then(pendingReservation).should(order).validatePaymentAttempt(PAYMENT_ATTEMPT_ID);
		then(paymentOperationRepository).should(order).findByDeduplicationKey("CONFIRM:" + RESERVATION_UID);
		then(pendingReservation).should(order).startPayment(NOW);
		then(pendingReservation).should(order).consumePaymentAttempt(PAYMENT_ATTEMPT_ID, NOW);
		then(inventoryManager).should(order).transitionHeldToOccupied(
			ACCOMMODATION_ID, CHECK_IN, CHECK_OUT, pendingReservation.getId(), NOW);
		then(paymentOperationRepository).should(order).save(org.mockito.ArgumentMatchers.any());
		then(outboxWriter).should(order).append(org.mockito.ArgumentMatchers.any());
	}

	@Test
	void missingPaymentAttemptIsRejectedBeforeReplayLookup() {
		givenReservationLocks(pendingReservation);

		assertPaymentAttemptRejected(request((UUID)null));

		then(paymentOperationRepository).shouldHaveNoInteractions();
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void wrongPaymentAttemptIsRejectedBeforeReplayLookup() {
		givenReservationLocks(pendingReservation);

		assertPaymentAttemptRejected(request(WRONG_PAYMENT_ATTEMPT_ID));

		then(paymentOperationRepository).shouldHaveNoInteractions();
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void sameConsumedPaymentAttemptCanReplayExistingOperationAfterReservationExpiry() {
		pendingReservation = Reservation.builder()
			.id(1L).reservationUid(RESERVATION_UID).accommodation(accommodation)
			.guest(Member.builder().id(GUEST_ID).build())
			.checkInDate(CHECK_IN).checkOutDate(CHECK_OUT)
			.totalPrice(100_000L).status(ReservationStatus.PAYMENT_PROCESSING).expiresAt(NOW)
			.paymentAttemptRequired(true)
			.paymentAttemptUid(PAYMENT_ATTEMPT_ID)
			.paymentAttemptStartedAt(NOW.minusSeconds(30))
			.paymentAttemptConsumedAt(NOW.minusSeconds(1))
			.build();
		givenReservationLocks(pendingReservation);
		PaymentOperation existing = existingOperation("pk-one", 100_000L);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.of(existing));

		Accepted replay = PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request(PAYMENT_ATTEMPT_ID).toConfirmation(), GUEST_ID));

		assertThat(replay.operationId()).isEqualTo(EXISTING_OPERATION_UID);
		assertThat(pendingReservation.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PROCESSING);
		then(paymentOperationRepository).should(org.mockito.Mockito.never())
			.save(org.mockito.ArgumentMatchers.any());
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void invalidPaymentAttemptCannotObserveExistingOperation() {
		givenReservationLocks(pendingReservation);
		PaymentOperation existing = existingOperation("pk-one", 100_000L);
		org.mockito.Mockito.lenient()
			.when(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.thenReturn(Optional.of(existing));

		assertPaymentAttemptRejected(request(WRONG_PAYMENT_ATTEMPT_ID));

		then(paymentOperationRepository).should(org.mockito.Mockito.never())
			.findByDeduplicationKey(org.mockito.ArgumentMatchers.anyString());
		then(paymentOperationRepository).should(org.mockito.Mockito.never())
			.save(org.mockito.ArgumentMatchers.any());
	}

	@Test
	void nonOwnerCreatesNeitherOperationNorOutbox() {
		givenReservationLocks(pendingReservation);

		assertThatThrownBy(
			() -> PaymentOperationResponseDto.Accepted
				.from(service.requestConfirmation(request().toConfirmation(), 999L)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_NOT_FOUND));

		assertThat(pendingReservation.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		then(paymentOperationRepository).shouldHaveNoInteractions();
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void identicalReplayReturnsSameOperationButDifferentRequestConflicts() {
		givenReservationLocks(pendingReservation);
		PaymentOperation existing = existingOperation("pk-one", 100_000L);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.of(existing));

		assertThat(PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request("pk-one", 100_000).toConfirmation(), GUEST_ID)).operationId())
			.isEqualTo(EXISTING_OPERATION_UID);
		assertThatThrownBy(() -> PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request("pk-two", 100_000).toConfirmation(), GUEST_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.PAYMENT_OPERATION_CONFLICT));

		assertThat(pendingReservation.getStatus()).isEqualTo(ReservationStatus.PAYMENT_PENDING);
		then(paymentOperationRepository).should(org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());
		then(inventoryManager).shouldHaveNoInteractions();
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void expiredReservationCreatesNeitherOperationNorOutbox() {
		pendingReservation = Reservation.builder()
			.id(1L).reservationUid(RESERVATION_UID).accommodation(accommodation)
			.guest(Member.builder().id(GUEST_ID).build())
			.checkInDate(CHECK_IN).checkOutDate(CHECK_OUT)
			.totalPrice(100_000L).status(ReservationStatus.PAYMENT_PENDING).expiresAt(NOW).build();
		requirePaymentAttempt(pendingReservation);
		givenReservationLocks(pendingReservation);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.empty());

		assertThatThrownBy(() -> PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request().toConfirmation(), GUEST_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.CANNOT_CONFIRM_EXPIRED_RESERVATION));

		then(paymentOperationRepository).should(org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void mismatchedInventoryCreatesNeitherOperationNorOutbox() {
		givenReservationLocks(pendingReservation);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.empty());
		org.mockito.BDDMockito.willThrow(
			new ReservationInventoryInvariantViolationException("owner mismatch"))
			.given(inventoryManager).transitionHeldToOccupied(
				ACCOMMODATION_ID, CHECK_IN, CHECK_OUT, pendingReservation.getId(), NOW);

		assertThatThrownBy(() -> PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request().toConfirmation(), GUEST_ID)))
			.isInstanceOf(ReservationInventoryInvariantViolationException.class);

		then(paymentOperationRepository).should(org.mockito.Mockito.never()).save(org.mockito.ArgumentMatchers.any());
		then(historyRepository).shouldHaveNoInteractions();
		then(outboxWriter).shouldHaveNoInteractions();
	}

	@Test
	void malformedOrderIdDoesNotAccessPersistence() {
		PaymentRequestDto.Confirm malformed = new PaymentRequestDto.Confirm(
			"pk", "not-a-uuid", 100_000, PAYMENT_ATTEMPT_ID);

		assertThatThrownBy(() -> PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(malformed.toConfirmation(), GUEST_ID)))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_INPUT_VALUE));

		then(reservationRepository).shouldHaveNoInteractions();
		then(inventoryManager).shouldHaveNoInteractions();
		then(paymentOperationRepository).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("대문자로 쓴 주문 ID도 예약 UID와 같은 UUID 값으로 비교해 결제 확인을 접수한다")
	void acceptsUppercaseOrderIdAsTheSameReservationUid() {
		givenReservationLocks(pendingReservation);
		given(paymentOperationRepository.findByDeduplicationKey("CONFIRM:" + RESERVATION_UID))
			.willReturn(Optional.empty());
		PaymentRequestDto.Confirm uppercase = new PaymentRequestDto.Confirm(
			"pk-one", RESERVATION_UID.toString().toUpperCase(Locale.ROOT), 100_000, PAYMENT_ATTEMPT_ID);

		Accepted accepted = PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(uppercase.toConfirmation(), GUEST_ID));

		assertThat(accepted.status()).isEqualTo(Status.PENDING);
		then(reservationRepository).should().findByReservationUidWithLock(RESERVATION_UID);
	}

	@Test
	@DisplayName("짧은 표기의 주문 ID는 0으로 채운 다른 UUID로 읽지 않고 조회 없이 거절한다")
	void rejectsShortFormOrderIdWithoutLookup() {
		PaymentRequestDto.Confirm shortForm = new PaymentRequestDto.Confirm(
			"pk-one", "1-1-1-1-1", 100_000, PAYMENT_ATTEMPT_ID);

		assertThatThrownBy(() -> service.requestConfirmation(shortForm.toConfirmation(), GUEST_ID))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_INPUT_VALUE));

		then(reservationRepository).shouldHaveNoInteractions();
	}

	private void givenReservationLocks(Reservation reservation) {
		given(reservationRepository.findByReservationUidWithLock(RESERVATION_UID))
			.willReturn(Optional.of(reservation));
	}

	private PaymentRequestDto.Confirm request() {
		return request(PAYMENT_ATTEMPT_ID);
	}

	private PaymentRequestDto.Confirm request(String paymentKey, int amount) {
		return new PaymentRequestDto.Confirm(
			paymentKey, RESERVATION_UID.toString(), amount, PAYMENT_ATTEMPT_ID);
	}

	private PaymentRequestDto.Confirm request(UUID paymentAttemptId) {
		return new PaymentRequestDto.Confirm("pk-one", RESERVATION_UID.toString(), 100_000, paymentAttemptId);
	}

	private void requirePaymentAttempt(Reservation reservation) {
		reservation.requirePaymentAttempt();
		reservation.issuePaymentAttempt(PAYMENT_ATTEMPT_ID, NOW.minusSeconds(30));
	}

	private void assertPaymentAttemptRejected(PaymentRequestDto.Confirm request) {
		Throwable thrown = catchThrowable(() -> PaymentOperationResponseDto.Accepted
			.from(service.requestConfirmation(request.toConfirmation(), GUEST_ID)));

		assertThat(thrown).isInstanceOf(CoreException.class);
		assertThat(((CoreException)thrown).getErrorType().getCode().name()).isEqualTo("R024");
	}

	private PaymentOperation existingOperation(String paymentKey, long amount) {
		return PaymentOperation.builder()
			.id(2L).operationUid(EXISTING_OPERATION_UID).reservation(pendingReservation).requesterMemberId(GUEST_ID)
			.status(kr.kro.airbob.core.domain.payment.PaymentOperationStatus.QUEUED)
			.paymentKey(paymentKey).expectedAmount(amount).deduplicationKey("CONFIRM:" + RESERVATION_UID)
			.build();
	}
}
