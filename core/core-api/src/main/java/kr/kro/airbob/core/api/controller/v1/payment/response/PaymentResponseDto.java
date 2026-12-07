package kr.kro.airbob.core.api.controller.v1.payment.response;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import kr.kro.airbob.core.domain.payment.PaymentDetail;
import kr.kro.airbob.core.domain.payment.PaymentStatus;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentResponseDto {

	public record HostPaymentInfo(Long totalAmount) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record GuestPaymentInfo(String method, Long totalAmount, PaymentStatus status,
		Instant approvedAt) {
	}

	@Builder
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PaymentInfo(
		String orderId,
		String paymentKey,
		String method,
		Long totalAmount,
		Long balanceAmount,
		PaymentStatus status,
		Instant requestedAt,
		Instant approvedAt,
		List<CancelInfo> cancels) {
		// 확정된 결제 + 취소 이력(거래 원장의 CANCEL/PARTIAL_CANCEL)
		public static PaymentInfo from(PaymentDetail payment) {
			List<CancelInfo> cancelInfos = payment.cancellations().stream()
				.map(CancelInfo::from)
				.toList();

			return PaymentInfo.builder()
				.orderId(payment.orderId())
				.paymentKey(payment.paymentKey())
				.method(payment.method().getDescription())
				.totalAmount(payment.totalAmount())
				.balanceAmount(payment.balanceAmount())
				.status(payment.status())
				.requestedAt(toUtcInstant(payment.createdAt()))
				.approvedAt(payment.approvedAt())
				.cancels(cancelInfos)
				.build();
		}
	}

	@Builder
	public record CancelInfo(
		Long cancelAmount,
		String cancelReason,
		Instant canceledAt) {
		public static CancelInfo from(PaymentDetail.Cancellation cancellation) {
			return CancelInfo.builder()
				.cancelAmount(cancellation.cancelAmount())
				.cancelReason(cancellation.cancelReason())
				.canceledAt(cancellation.canceledAt())
				.build();
		}
	}

	private static Instant toUtcInstant(LocalDateTime dateTime) {
		return dateTime == null ? null : dateTime.toInstant(ZoneOffset.UTC);
	}
}
