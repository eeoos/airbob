package kr.kro.airbob.core.api.controller.v1.payment.response;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import kr.kro.airbob.core.domain.payment.PaymentOperationDetail;
import kr.kro.airbob.core.domain.payment.PaymentOperationDetailRow;
import kr.kro.airbob.core.domain.payment.PaymentOperationReceipt;
import kr.kro.airbob.core.domain.payment.PaymentOperationStatus;
import kr.kro.airbob.core.domain.payment.PaymentOperationType;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentOperationResponseDto {

	public enum Status {
		PENDING, PROCESSING, SUCCEEDED, FAILED, REQUIRES_REVIEW;

		public static Status from(PaymentOperationStatus status) {
			return switch (status) {
				case QUEUED, WAITING_RETRY -> PENDING;
				case EXECUTING -> PROCESSING;
				case APPLIED -> SUCCEEDED;
				case DECLINED -> FAILED;
				case MANUAL_REVIEW -> REQUIRES_REVIEW;
			};
		}
	}

	public enum NextAction {
		POLL,
		START_NEW_CHECKOUT,
		RETRY_CANCELLATION,
		CONTACT_SUPPORT,
		NONE;

		public static NextAction from(PaymentOperationDetail.NextAction action) {
			return switch (action) {
				case POLL -> POLL;
				case START_NEW_CHECKOUT -> START_NEW_CHECKOUT;
				case RETRY_CANCELLATION -> RETRY_CANCELLATION;
				case CONTACT_SUPPORT -> CONTACT_SUPPORT;
				case NONE -> NONE;
			};
		}
	}

	public record Accepted(
		UUID operationId,
		Status status,
		String statusUrl) {
		public static Accepted from(PaymentOperationReceipt receipt) {
			UUID operationUid = receipt.operationUid();
			return new Accepted(operationUid, Status.from(receipt.status()),
				"/api/v1/payment-operations/" + operationUid);
		}
	}

	public record Cancellation(
		UUID operationId,
		Status status,
		String statusUrl,
		boolean completedSynchronously) {
		public static Cancellation from(PaymentOperationReceipt receipt) {
			if (receipt.completedSynchronously()) {
				return completed();
			}
			UUID operationUid = receipt.operationUid();
			return new Cancellation(
				operationUid,
				Status.from(receipt.status()),
				"/api/v1/payment-operations/" + operationUid,
				false);
		}

		public static Cancellation completed() {
			return new Cancellation(null, Status.SUCCEEDED, null, true);
		}
	}

	public record Detail(
		UUID operationId,
		UUID orderId,
		Status status,
		String failureCode,
		Instant updatedAt,
		NextAction nextAction,
		Long retryAfterSeconds,
		String userMessage,
		Instant serverTime,
		String userFailureCode) {
		public static Detail from(PaymentOperationDetail detail) {
			PaymentOperationDetailRow operation = detail.operation();
			PaymentOperationStatus operationStatus = operation.status();
			NextAction nextAction = NextAction.from(detail.nextAction());
			return new Detail(
				operation.operationUid(),
				operation.reservationUid(),
				Status.from(operationStatus),
				operationStatus == PaymentOperationStatus.DECLINED
					|| operationStatus == PaymentOperationStatus.MANUAL_REVIEW
						? operation.failureCode() : null,
				operation.updatedAt().toInstant(ZoneOffset.UTC),
				nextAction,
				detail.retryAfterSeconds(),
				userMessage(operationStatus, operation.operationType(), nextAction),
				detail.serverTime(),
				userFailureCode(operationStatus, operation.operationType()));
		}

		private static String userFailureCode(
			PaymentOperationStatus status,
			PaymentOperationType operationType) {
			return switch (status) {
				case DECLINED -> operationType == PaymentOperationType.CANCEL
					? "PAYMENT_CANCELLATION_DECLINED"
					: "PAYMENT_DECLINED";
				case MANUAL_REVIEW -> "PAYMENT_REVIEW_REQUIRED";
				case QUEUED, EXECUTING, WAITING_RETRY, APPLIED -> null;
			};
		}

		private static String userMessage(
			PaymentOperationStatus status,
			PaymentOperationType operationType,
			NextAction nextAction) {
			if (status == PaymentOperationStatus.APPLIED) {
				return operationType == PaymentOperationType.CANCEL
					? "예약 취소가 완료되었습니다."
					: "결제가 완료되어 예약이 확정되었습니다.";
			}
			return switch (nextAction) {
				case POLL -> operationType == PaymentOperationType.CANCEL
					? "예약 취소 결과를 확인하고 있습니다. 잠시 후 다시 확인해 주세요."
					: "결제 결과를 확인하고 있습니다. 잠시 후 다시 확인해 주세요.";
				case START_NEW_CHECKOUT ->
					"결제가 완료되지 않았습니다. 새 견적을 받은 뒤 예약을 다시 진행해 주세요.";
				case RETRY_CANCELLATION -> "결제 취소가 완료되지 않았습니다. 취소를 다시 요청해 주세요.";
				case CONTACT_SUPPORT -> operationType == PaymentOperationType.CANCEL
					? "예약 취소 상태에 추가 확인이 필요합니다. 고객센터에 문의해 주세요."
					: "결제 상태에 추가 확인이 필요합니다. 고객센터에 문의해 주세요.";
				case NONE -> "현재 예약 상태를 확인해 주세요.";
			};
		}
	}
}
