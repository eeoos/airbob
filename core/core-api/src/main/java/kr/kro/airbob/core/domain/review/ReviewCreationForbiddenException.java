package kr.kro.airbob.core.domain.review;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReviewCreationForbiddenException extends BaseException {

	public ReviewCreationForbiddenException() {
		super(ErrorType.REVIEW_CREATION_DENIED);
	}
}
