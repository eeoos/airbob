package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CoreExceptionTest {

	@Test
	@DisplayName("메시지는 ErrorType의 메시지이고 원인 예외를 그대로 잇는다")
	void keepsTheErrorTypeMessageAndTheCause() {
		IOException cause = new IOException("connection refused");

		CoreException exception = new CoreException(ErrorType.SEARCH_UNAVAILABLE, cause);

		assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE);
		assertThat(exception.getMessage()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE.getMessage());
		assertThat(exception.getCause()).isSameAs(cause);
	}

	@Test
	@DisplayName("원인 없이 만들면 원인이 없다")
	void hasNoCauseWithoutOne() {
		CoreException exception = new CoreException(ErrorType.WISHLIST_NOT_FOUND);

		assertThat(exception.getMessage()).isEqualTo(ErrorType.WISHLIST_NOT_FOUND.getMessage());
		assertThat(exception.getCause()).isNull();
		assertThat(exception.getData()).isNull();
	}

	@Test
	@DisplayName("data를 담아 만들면 메시지는 ErrorType의 메시지이고 data를 그대로 돌려준다")
	void keepsTheData() {
		ErrorField field = new ErrorField("title", "title은(는) 필수 입력 항목입니다.");

		CoreException exception = new CoreException(ErrorType.PUBLISHING_VALIDATION_FAILED, field);

		assertThat(exception.getData()).isSameAs(field);
		assertThat(exception.getMessage()).isEqualTo(ErrorType.PUBLISHING_VALIDATION_FAILED.getMessage());
		assertThat(exception.getCause()).isNull();
	}
}
