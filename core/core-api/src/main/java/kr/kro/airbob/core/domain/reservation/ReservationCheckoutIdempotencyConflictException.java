package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationCheckoutIdempotencyConflictException extends BaseException {
	public ReservationCheckoutIdempotencyConflictException() {
		super(ErrorType.RESERVATION_CHECKOUT_IDEMPOTENCY_CONFLICT);
	}
}
