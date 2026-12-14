package kr.kro.airbob.core.domain.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.payment.messaging.event.PaymentOperationExecutionRequestedV1;
import kr.kro.airbob.core.domain.reservation.Reservation;
import kr.kro.airbob.core.domain.reservation.ReservationHistoryWriter;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventoryManager;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.messaging.outbox.application.OutboxWriter;
import kr.kro.airbob.core.support.persistence.history.ChangeType;
import kr.kro.airbob.core.support.validation.RequestValueFormat;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentOperationCommandService {

	private final ReservationReader reservationReader;
	private final ReservationInventoryManager inventoryManager;
	private final PaymentOperationReader operationReader;
	private final PaymentOperationWriter operationWriter;
	private final ReservationHistoryWriter reservationHistoryWriter;
	private final OutboxWriter outboxWriter;
	private final Clock clock;

	@Transactional(isolation = Isolation.READ_COMMITTED)
	public PaymentOperationReceipt requestConfirmation(PaymentConfirmation request, Long memberId) {
		UUID reservationUid = parseReservationUid(request.orderId());
		Reservation reservation = reservationReader.readByUidForUpdate(reservationUid);
		if (!reservation.belongsToGuest(memberId)) {
			throw new CoreException(ErrorType.RESERVATION_NOT_FOUND);
		}
		if (!reservation.matchesPaymentRequest(reservationUid, request.amount().longValue())) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
		reservation.validatePaymentAttempt(request.paymentAttemptId());

		String deduplicationKey = "CONFIRM:" + reservationUid;
		Optional<PaymentOperation> existing = operationReader.findByDeduplicationKey(deduplicationKey);
		if (existing.isPresent()) {
			return replayOrConflict(existing.get(), request);
		}

		Instant now = clock.instant();
		if (!reservation.startPayment(now)) {
			throw new CoreException(ErrorType.CANNOT_CONFIRM_EXPIRED_RESERVATION);
		}
		reservation.consumePaymentAttempt(request.paymentAttemptId(), now);
		inventoryManager.transitionHeldToOccupied(
			reservation.getAccommodation().getId(),
			reservation.getCheckInDate(),
			reservation.getCheckOutDate(),
			reservation.getId(),
			now);
		PaymentOperation operation = PaymentOperation.createConfirmation(
			reservation, memberId, request.paymentKey(), request.amount(), now);
		operationWriter.create(operation);
		reservationHistoryWriter.recordSystem(
			reservation, ChangeType.STATUS_CHANGE, "결제 승인 처리 시작", "PAYMENT_OPERATION");
		outboxWriter.append(new PaymentOperationExecutionRequestedV1(
			operation.getOperationUid(),
			reservationUid,
			operation.getDispatchGeneration()));
		return PaymentOperationReceipt.accepted(operation);
	}

	private PaymentOperationReceipt replayOrConflict(PaymentOperation operation, PaymentConfirmation request) {
		if (!operation.matchesConfirmation(request.paymentKey(), request.amount().longValue())) {
			throw new CoreException(ErrorType.PAYMENT_OPERATION_CONFLICT);
		}
		return PaymentOperationReceipt.accepted(operation);
	}

	// 주문 ID는 예약 UID, 8-4-4-4-12 36자만 읽고(짧은 표기를 다른 UUID로 바꿔 받지 않음) UUID 값으로 비교
	// 대소문자만 다른 표기는 같은 값(결정 J9)
	private UUID parseReservationUid(String orderId) {
		if (!RequestValueFormat.isUuid(orderId)) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
		return UUID.fromString(orderId);
	}
}
