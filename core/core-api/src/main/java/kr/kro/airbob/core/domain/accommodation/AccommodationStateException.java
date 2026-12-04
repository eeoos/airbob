package kr.kro.airbob.core.domain.accommodation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class AccommodationStateException extends BaseException {

	public AccommodationStateException() {
		super(ErrorType.ACCOMMODATION_NOT_PUBLISHED);
	}
}
