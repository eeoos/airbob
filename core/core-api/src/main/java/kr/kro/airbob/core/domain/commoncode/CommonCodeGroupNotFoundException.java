package kr.kro.airbob.core.domain.commoncode;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class CommonCodeGroupNotFoundException extends BaseException {

	public CommonCodeGroupNotFoundException() {
		super(ErrorType.COMMON_CODE_GROUP_NOT_FOUND);
	}
}
