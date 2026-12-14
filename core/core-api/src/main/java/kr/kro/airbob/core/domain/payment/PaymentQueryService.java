package kr.kro.airbob.core.domain.payment;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PaymentQueryService {

	private final PaymentReader paymentReader;
	private final PaymentTransactionReader transactionReader;

	@Transactional(readOnly = true)
	public PaymentDetail getPaymentByPaymentKey(String paymentKey, Long memberId) {
		Payment payment = paymentReader.readByPaymentKey(paymentKey);
		validateOwner(payment, memberId);
		return PaymentDetail.of(payment, transactionReader.readCancellations(payment.getId()));
	}

	@Transactional(readOnly = true)
	public PaymentDetail getPaymentByOrderId(UUID orderId, Long memberId) {
		// 주문 ID는 예약 UID의 표준 표기(소문자)로 저장되므로 대문자로 받아도 같은 표기로 찾음
		Payment payment = paymentReader.readByOrderId(orderId.toString());
		validateOwner(payment, memberId);
		return PaymentDetail.of(payment, transactionReader.readCancellations(payment.getId()));
	}

	private void validateOwner(Payment payment, Long memberId) {
		if (!payment.getReservation().getGuest().getId().equals(memberId)) {
			throw new CoreException(ErrorType.PAYMENT_NOT_FOUND);
		}
	}

}
