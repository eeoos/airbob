package kr.kro.airbob.core.domain.commoncode;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CommonCodeDuplicateException extends BaseException {

	public CommonCodeDuplicateException() {
		super(ErrorType.COMMON_CODE_DUPLICATE);
	}

	public CommonCodeDuplicateException(Throwable cause) {
		super(cause, ErrorType.COMMON_CODE_DUPLICATE);
	}
}
