package kr.kro.airbob.core.support.error;

// 도메인 예외 클래스를 CoreException으로 옮기는 동안의 다리
// 모든 하위 클래스를 옮긴 뒤 삭제
public class BaseException extends CoreException {

	// 상세 메시지는 응답과 로그 어디에도 쓰이지 않아 버림
	public BaseException(String message, ErrorType errorType) {
		super(errorType);
	}

	public BaseException(ErrorType errorType) {
		super(errorType);
	}

	public BaseException(Throwable cause, ErrorType errorType) {
		super(errorType, cause);
	}
}
