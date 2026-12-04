package kr.kro.airbob.core.domain.auth;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class InvalidPasswordException extends BaseException {

	public InvalidPasswordException() {
		super(ErrorType.INVALID_PASSWORD);
	}
}
