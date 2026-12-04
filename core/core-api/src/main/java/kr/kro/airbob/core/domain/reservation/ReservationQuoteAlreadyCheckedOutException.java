package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationQuoteAlreadyCheckedOutException extends BaseException {
	public ReservationQuoteAlreadyCheckedOutException() {
		super(ErrorType.RESERVATION_QUOTE_ALREADY_CHECKED_OUT);
	}
}
