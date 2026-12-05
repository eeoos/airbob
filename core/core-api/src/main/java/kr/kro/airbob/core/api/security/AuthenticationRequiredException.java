package kr.kro.airbob.core.api.security;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class AuthenticationRequiredException extends BaseException {

	public AuthenticationRequiredException() {
		super(ErrorType.UNAUTHORIZED_ACCESS);
	}
}
