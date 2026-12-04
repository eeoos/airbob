package kr.kro.airbob.core.domain.member;

import kr.kro.airbob.core.support.error.BaseException;
import kr.kro.airbob.core.support.error.ErrorType;

public class MemberRoleChangeNotAllowedException extends BaseException {

	public MemberRoleChangeNotAllowedException() {
		super(ErrorType.MEMBER_ROLE_CHANGE_NOT_ALLOWED);
	}
}
