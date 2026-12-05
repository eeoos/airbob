package kr.kro.airbob.core.domain.commoncode;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CommonCodeGroupDuplicateException extends BaseException {

	public CommonCodeGroupDuplicateException() {
		super(ErrorType.COMMON_CODE_GROUP_DUPLICATE);
	}

	public CommonCodeGroupDuplicateException(Throwable cause) {
		super(cause, ErrorType.COMMON_CODE_GROUP_DUPLICATE);
	}
}
