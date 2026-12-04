package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationQuoteNotFoundException extends BaseException {
	public ReservationQuoteNotFoundException() {
		super(ErrorType.RESERVATION_QUOTE_NOT_FOUND);
	}
}
