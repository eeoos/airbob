package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import kr.kro.airbob.core.api.input.ApiRouteCatalog;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;

@DisplayName("검색 서비스 장애 응답 계약 테스트")
class SearchUnavailableExceptionHandlerTest {

	@Test
	@DisplayName("검색 장애는 HTTP 503과 SE001 오류 응답으로 변환한다")
	void mapsSearchFailureToServiceUnavailableResponse() {
		ApiControllerAdvice handler = new ApiControllerAdvice(ApiRouteCatalog.from(Map.of()));

		ResponseEntity<ApiResponse<?>> response = handler.handleCoreException(
			new CoreException(ErrorType.SEARCH_UNAVAILABLE, new IOException("connection refused")));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(response.getBody()).isNotNull();
		assertThat(response.getBody().getResult()).isEqualTo(ApiResponse.ResultType.ERROR);
		assertThat(response.getBody().getError().code()).isEqualTo("SE001");
	}
}
