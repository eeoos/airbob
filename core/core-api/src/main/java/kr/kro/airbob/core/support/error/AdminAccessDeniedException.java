package kr.kro.airbob.core.support.error;

public class AdminAccessDeniedException extends BaseException {

	public AdminAccessDeniedException() {
		super(ErrorType.ADMIN_ACCESS_DENIED);
	}
}
