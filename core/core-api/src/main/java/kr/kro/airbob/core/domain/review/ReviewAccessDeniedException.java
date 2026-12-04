package kr.kro.airbob.core.domain.review;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class ReviewAccessDeniedException extends BaseException {

	public ReviewAccessDeniedException() {
		super(ErrorType.REVIEW_ACCESS_DENIED);
	}
}
