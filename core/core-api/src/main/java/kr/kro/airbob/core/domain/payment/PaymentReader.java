package kr.kro.airbob.core.domain.payment;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.payment.repository.PaymentRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 결제 조회 구현 컴포넌트. */
@Component
@RequiredArgsConstructor
public class PaymentReader {

	private final PaymentRepository paymentRepository;

	public Payment readByPaymentKey(String paymentKey) {
		return paymentRepository.findByPaymentKey(paymentKey)
			.orElseThrow(() -> new CoreException(ErrorType.PAYMENT_NOT_FOUND));
	}

	public Payment readByOrderId(String orderId) {
		return paymentRepository.findByOrderId(orderId)
			.orElseThrow(() -> new CoreException(ErrorType.PAYMENT_NOT_FOUND));
	}

	/** 예약의 결제 행을 FOR UPDATE로 잠근다. 예약 행을 먼저 잠근 뒤에 부른다. */
	public Payment readByReservationIdForUpdate(Long reservationId) {
		return paymentRepository.findByReservationIdWithLock(reservationId)
			.orElseThrow(() -> new CoreException(ErrorType.PAYMENT_NOT_FOUND));
	}
}
