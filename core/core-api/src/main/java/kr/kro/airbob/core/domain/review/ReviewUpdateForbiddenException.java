package kr.kro.airbob.core.domain.review;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReviewUpdateForbiddenException extends BaseException {

	public ReviewUpdateForbiddenException() {
		super(ErrorType.REVIEW_UPDATE_FORBIDDEN);
	}
}
