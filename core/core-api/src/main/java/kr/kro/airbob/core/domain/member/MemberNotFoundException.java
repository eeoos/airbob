package kr.kro.airbob.core.domain.member;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class MemberNotFoundException extends BaseException {

	public MemberNotFoundException() {
		super(ErrorType.MEMBER_NOT_FOUND);
	}
}
