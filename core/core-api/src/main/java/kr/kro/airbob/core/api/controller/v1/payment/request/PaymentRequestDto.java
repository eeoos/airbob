package kr.kro.airbob.core.api.controller.v1.payment.request;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.payment.PaymentCancellation;
import kr.kro.airbob.core.domain.payment.PaymentConfirmation;
import kr.kro.airbob.core.domain.payment.PaymentOperation;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentRequestDto {

	public record Confirm(
		@NotBlank @Size(min = 1, max = 200) String paymentKey,
		@NotBlank String orderId,
		@NotNull @Positive Integer amount,
		@NotNull UUID paymentAttemptId) {
		public PaymentConfirmation toConfirmation() {
			return new PaymentConfirmation(paymentKey, orderId, amount, paymentAttemptId);
		}
	}

	public record Cancel(
		@NotBlank(message = "취소 사유는 필수입니다.") @Size(min = 1, max = PaymentOperation.CANCELLATION_REASON_MAX_LENGTH, message = "취소 사유는 200자 이하여야 합니다.") String cancelReason,

		@Positive(message = "취소 금액은 0보다 커야 합니다.") Long cancelAmount // 취소 금액, null이면 전액 취소
	) {
		public PaymentCancellation toCancellation() {
			return new PaymentCancellation(cancelReason, cancelAmount);
		}
	}

}
