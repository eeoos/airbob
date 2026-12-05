package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.logging.LogLevel;
import org.springframework.http.HttpStatus;

class ErrorCodeContractTest {

	@Test
	@DisplayName("모든 ErrorType이 서로 다른 ErrorCode를 하나씩 쓰고, 쓰이지 않는 ErrorCode가 없다")
	void mapsEveryErrorTypeToItsOwnErrorCode() {
		assertThat(ErrorType.values())
			.extracting(ErrorType::getCode)
			.containsExactlyInAnyOrder(ErrorCode.values());
	}

	@Test
	void publishingValidationUsesItsOwnAccommodationErrorCode() {
		assertThat(ErrorType.PUBLISHING_VALIDATION_FAILED.getCode().name()).isEqualTo("A009");
	}

	@Test
	@DisplayName("ErrorType의 로그 레벨은 HTTP 상태로 정한다: 500은 ERROR, 503은 WARN, 4xx는 INFO")
	void assignsTheLogLevelByHttpStatus() {
		assertThat(ErrorType.values()).allSatisfy(errorType -> assertThat(errorType.getLogLevel())
			.as(errorType.name())
			.isEqualTo(expectedLogLevel(errorType.getStatus())));
	}

	private static LogLevel expectedLogLevel(HttpStatus status) {
		if (status == HttpStatus.SERVICE_UNAVAILABLE) {
			return LogLevel.WARN;
		}
		return status.is5xxServerError() ? LogLevel.ERROR : LogLevel.INFO;
	}
}
