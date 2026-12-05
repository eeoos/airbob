package kr.kro.airbob.core.domain.review;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReviewNotFoundException extends BaseException {

	public ReviewNotFoundException() {
		super(ErrorType.REVIEW_NOT_FOUND);
	}
}
