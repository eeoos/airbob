package kr.kro.airbob.core.support.error;

import lombok.Getter;

@Getter
public class CoreException extends RuntimeException {

	private final ErrorType errorType;

	private final Object data;

	public CoreException(ErrorType errorType) {
		super(errorType.getMessage());
		this.errorType = errorType;
		this.data = null;
	}

	public CoreException(ErrorType errorType, Object data) {
		super(errorType.getMessage());
		this.errorType = errorType;
		this.data = data;
	}

	// 템플릿에 없는 생성자
	// 바꿔 던진 예외의 원인을 로그의 스택 트레이스에 남기기 위한 것
	public CoreException(ErrorType errorType, Throwable cause) {
		super(errorType.getMessage(), cause);
		this.errorType = errorType;
		this.data = null;
	}
}
