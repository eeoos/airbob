package kr.kro.airbob.core.domain.accommodation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class AccommodationNotFoundException extends BaseException {

	public AccommodationNotFoundException() {
		super(ErrorType.ACCOMMODATION_NOT_FOUND);
	}
}
