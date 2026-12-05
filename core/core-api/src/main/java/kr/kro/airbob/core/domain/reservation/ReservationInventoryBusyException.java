package kr.kro.airbob.core.domain.reservation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReservationInventoryBusyException extends BaseException {
	public ReservationInventoryBusyException(Throwable cause) {
		super(cause, ErrorType.RESERVATION_INVENTORY_BUSY);
	}
}
