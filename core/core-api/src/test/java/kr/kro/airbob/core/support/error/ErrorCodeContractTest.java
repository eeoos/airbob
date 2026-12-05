package kr.kro.airbob.core.support.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
}
