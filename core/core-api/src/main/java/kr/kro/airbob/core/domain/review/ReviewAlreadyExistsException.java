package kr.kro.airbob.core.domain.review;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReviewAlreadyExistsException extends BaseException {

	public ReviewAlreadyExistsException() {
		super(ErrorType.REVIEW_ALREADY_EXISTS);
	}
}
