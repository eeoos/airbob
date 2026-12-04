package kr.kro.airbob.core.domain.accommodation;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class AccommodationAccessDeniedException extends BaseException {

	public AccommodationAccessDeniedException() {
		super(ErrorType.ACCOMMODATION_ACCESS_DENIED);
	}
}
