package kr.kro.airbob.core.domain.member;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class DuplicatedEmailException extends BaseException {

	public DuplicatedEmailException() {
		super(ErrorType.EMAIL_DUPLICATION);
	}

	public DuplicatedEmailException(Throwable cause) {
		super(cause, ErrorType.EMAIL_DUPLICATION);
	}
}
