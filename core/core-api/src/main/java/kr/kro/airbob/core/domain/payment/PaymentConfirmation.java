package kr.kro.airbob.core.domain.payment;

import java.util.UUID;

/**
 * 결제 승인 요청
 * orderId는 예약 UID
 * amount와 paymentAttemptId는 결제 시도 발급 값과 같아야 함
 */
public record PaymentConfirmation(
	String paymentKey,
	UUID orderId,
	Integer amount,
	UUID paymentAttemptId) {
}
