package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.payment.PaymentOperationInvariantViolationException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;

@ExtendWith(OutputCaptureExtension.class)
class ApiControllerAdviceMvcTest {

	private static final String SENSITIVE_PROVIDER_DETAIL = "provider_response=secret-payment-key-and-raw-body";
	private static final String HARMLESS_REJECTED_VALUE = "ordinary-visible-value";

	private MockMvc mockMvc;
	private Logger adviceLogger;
	private ListAppender<ILoggingEvent> logs;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.standaloneSetup(new FailureController())
			.setControllerAdvice(new ApiControllerAdvice())
			.build();
		adviceLogger = (Logger)LoggerFactory.getLogger(ApiControllerAdvice.class);
		logs = new ListAppender<>();
		logs.start();
		adviceLogger.addAppender(logs);
	}

	@AfterEach
	void stopCapturingLogs() {
		adviceLogger.detachAppender(logs);
	}

	@Test
	@DisplayName("없는 자원 404 로그는 퍼센트 인코딩한 결제 키 조회 경로도 디코딩 뒤 판정해 키를 가린다")
	void masksPaymentKeyInNoResourceLog() {
		String paymentKey = "tk_x2_secret_payment_key";

		ResponseEntity<ApiResponse<?>> response = new ApiControllerAdvice().handleNoResourceFoundException(
			new NoResourceFoundException(HttpMethod.GET, "/api/v1/%70ayments/" + paymentKey + "/",
				"api/v1/%70ayments/" + paymentKey),
			new MockHttpServletRequest("GET", "/api/v1/%70ayments/" + paymentKey + "/"));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.isEqualTo("No Resource Found: /api/v1/payments/{paymentKey}/");
	}

	@Test
	@DisplayName("매핑이 없는 요청의 404 로그도 퍼센트 인코딩과 끝 /가 섞인 결제 키 조회 경로의 키를 가린다")
	void masksPaymentKeyInNoHandlerLogThroughMvc() throws Exception {
		String paymentKey = "tk_x2_secret_payment_key";

		mockMvc.perform(get(URI.create("/api/v1/%70ayments/" + paymentKey + "/")))
			.andExpect(status().isNotFound());

		assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage)
			.anySatisfy(message -> assertThat(message).contains("/api/v1/payments/{paymentKey}/"))
			.allSatisfy(message -> assertThat(message).doesNotContain(paymentKey));
	}

	@Test
	@DisplayName("성공 응답은 result SUCCESS와 data를 담고 null인 error도 키로 남긴다")
	void wrapsSuccessfulResultsInTheResultEnvelope() throws Exception {
		mockMvc.perform(get("/test/errors/success"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"result":"SUCCESS","data":"ok","error":null}
				""", true));
	}

	@Test
	@DisplayName("CoreException은 ErrorType의 상태와 result ERROR, 코드·메시지로 응답하고 null인 data도 키로 남긴다")
	void respondsWithTheErrorTypeOfACoreException() throws Exception {
		mockMvc.perform(get("/test/errors/core-client"))
			.andExpect(status().isNotFound())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"W001","message":"%s","data":null}}
				""".formatted(ErrorType.WISHLIST_NOT_FOUND.getMessage()), true));
	}

	@Test
	@DisplayName("클라이언트 오류는 INFO로 코드와 메시지만 한 줄 남긴다")
	void logsClientErrorsAtInfoWithoutStackTrace() throws Exception {
		mockMvc.perform(get("/test/errors/core-client"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage())
				.contains("W001")
				.contains(ErrorType.WISHLIST_NOT_FOUND.getMessage());
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	@Test
	@DisplayName("일시적인 의존성 장애는 WARN으로 원인까지 스택 트레이스를 남긴다")
	void logsUnavailableDependenciesAtWarnWithTheirCause() throws Exception {
		mockMvc.perform(get("/test/errors/core-unavailable"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.error.code").value("SE001"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.WARN);
			assertThat(event.getFormattedMessage()).contains("SE001");
			assertThat(event.getThrowableProxy().getClassName()).isEqualTo(CoreException.class.getName());
			assertThat(event.getThrowableProxy().getCause().getClassName()).isEqualTo(IOException.class.getName());
		});
	}

	@Test
	@DisplayName("원인이 없는 일시적 거절(경합 등)은 WARN으로 코드와 메시지만 한 줄 남긴다")
	void logsUnavailableWithoutCauseAtWarnWithoutStackTrace() throws Exception {
		mockMvc.perform(get("/test/errors/core-contended"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.error.code").value("CP012"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.WARN);
			assertThat(event.getFormattedMessage())
				.contains("CP012")
				.contains(ErrorType.COUPON_ISSUE_CONTENDED.getMessage());
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	@Test
	@DisplayName("서버 결함은 ERROR로 스택 트레이스를 남긴다")
	void logsServerFailuresAtErrorWithStackTrace() throws Exception {
		mockMvc.perform(get("/test/errors/core-server"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.error.code").value("R007"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.ERROR);
			assertThat(event.getFormattedMessage()).contains("R007");
			assertThat(event.getThrowableProxy()).isNotNull();
		});
	}

	@Test
	void mapsPaymentOperationInvariantViolationsToGenericInternalServerError(
		CapturedOutput output) throws Exception {
		mockMvc.perform(get("/test/errors/payment-invariant"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.result").value("ERROR"))
			.andExpect(jsonPath("$.error.code").value("C003"))
			.andExpect(content().string(not(containsString(SENSITIVE_PROVIDER_DETAIL))));

		assertThat(output).doesNotContain(SENSITIVE_PROVIDER_DETAIL);
	}

	@Test
	@DisplayName("이미 예약된 날짜는 409/R002로 응답하고 INFO 한 줄만 남긴다")
	void mapsOccupiedReservationDatesToConflictAndLogsThemAtInfo() throws Exception {
		mockMvc.perform(get("/test/errors/reservation-conflict"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error.code").value("R002"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains("R002");
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	@Test
	void keepsExpectedPaymentOperationRequestConflictsAsConflict() throws Exception {
		mockMvc.perform(get("/test/errors/payment-conflict"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error.code").value("P006"));
	}

	@Test
	@DisplayName("CoreException의 필드 오류 data는 응답의 error.data로 그대로 옮기고 INFO 한 줄에 함께 남긴다")
	void passesFieldErrorDataThroughAndLogsIt() throws Exception {
		mockMvc.perform(get("/test/errors/publishing-field"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"A009","message":"%s",
				"data":[{"field":"title","reason":"title은(는) 필수 입력 항목입니다."}]}}
				""".formatted(ErrorType.PUBLISHING_VALIDATION_FAILED.getMessage()), true));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains("A009").contains("title");
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	@Test
	@DisplayName("재고 잠금 경합(R025)은 Retry-After: 1과 함께 503으로 응답하고 WARN 한 줄만 남긴다")
	void mapsInventoryContentionToRetryableBusyWithOneWarningLine() throws Exception {
		mockMvc.perform(get("/test/errors/reservation-inventory-busy"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string("Retry-After", "1"))
			.andExpect(jsonPath("$.error.code").value("R025"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.WARN);
			assertThat(event.getFormattedMessage()).contains("R025");
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	@Test
	@DisplayName("입력 검증 오류는 error.data에 필드와 사유만 담고 거절 값은 응답·로그 어디에도 남기지 않는다")
	void returnsFieldAndReasonWithoutRejectedValueForValidation(
		CapturedOutput output) throws Exception {
		mockMvc.perform(post("/test/errors/validation/ordinary")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"displayName":"%s"}
				""".formatted(HARMLESS_REJECTED_VALUE)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.result").value("ERROR"))
			.andExpect(jsonPath("$.error.code").value("C001"))
			.andExpect(jsonPath("$.error.data.length()").value(1))
			.andExpect(jsonPath("$.error.data[0].field").value("displayName"))
			.andExpect(jsonPath("$.error.data[0].reason").isNotEmpty())
			.andExpect(jsonPath("$.error.data[0].value").doesNotExist())
			.andExpect(content().string(not(containsString(HARMLESS_REJECTED_VALUE))));

		assertThat(output)
			.contains("fields=[displayName]")
			.contains("constraints=[Size]")
			.doesNotContain(HARMLESS_REJECTED_VALUE);
		assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO);
	}

	@Test
	void unsupportedHttpMethodsReturn405AndTheAllowedMethods() throws Exception {
		mockMvc.perform(post("/test/errors/success"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(header().string("Allow", containsString("GET")))
			.andExpect(jsonPath("$.error.code").value("C002"));
	}

	@Test
	@DisplayName("경로 값의 형 오류는 400(C004)으로 응답하고 로그에는 매개변수 이름과 기대 형만 남기고 거절 값은 남기지 않는다")
	void logsTypeMismatchWithoutRejectedValue() throws Exception {
		mockMvc.perform(get("/test/errors/typed/{id}", "x2probe\nFORGED-LINE"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C004"));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage())
				.contains("'id'")
				.contains("'Long'")
				.doesNotContain("x2probe")
				.doesNotContain("FORGED-LINE");
		});
	}

	@ParameterizedTest
	@ValueSource(strings = {"/test/errors/typed/{id}", "/test/errors/uuid/{id}"})
	@DisplayName("공백만 있어 변환 뒤 사라진 숫자·UUID 경로 값은 500 대신 400(C004)으로 응답한다")
	void rejectsPathVariablesMissingAfterConversion(String path) throws Exception {
		mockMvc.perform(get(path, " "))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C004"));

		assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO);
	}

	@Test
	@DisplayName("매핑에 없는 경로 변수 이름은 매핑 결함이라 500(C003)으로 응답한다")
	void keepsUndeclaredPathVariablesAsServerErrors() throws Exception {
		mockMvc.perform(get("/test/errors/undeclared/1"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.error.code").value("C003"));
	}

	@RestController
	private static final class FailureController {
		@GetMapping("/test/errors/success")
		ApiResponse<String> success() {
			return ApiResponse.success("ok");
		}

		@GetMapping("/test/errors/core-client")
		void throwClientError() {
			throw new CoreException(ErrorType.WISHLIST_NOT_FOUND);
		}

		@GetMapping("/test/errors/core-unavailable")
		void throwSearchUnavailable() {
			throw new CoreException(ErrorType.SEARCH_UNAVAILABLE, new IOException("connection refused"));
		}

		@GetMapping("/test/errors/core-contended")
		void throwContended() {
			throw new CoreException(ErrorType.COUPON_ISSUE_CONTENDED);
		}

		@GetMapping("/test/errors/core-server")
		void throwServerError() {
			throw new CoreException(ErrorType.RESERVATION_STATE_CHANGE_FAILED);
		}

		@GetMapping("/test/errors/payment-invariant")
		void paymentInvariant() {
			throw new PaymentOperationInvariantViolationException(SENSITIVE_PROVIDER_DETAIL);
		}

		@GetMapping("/test/errors/payment-conflict")
		void paymentConflict() {
			throw new CoreException(ErrorType.PAYMENT_OPERATION_CONFLICT);
		}

		@GetMapping("/test/errors/publishing-field")
		void publishingField() {
			throw new CoreException(ErrorType.PUBLISHING_VALIDATION_FAILED,
				List.of(new ErrorField("title", "title은(는) 필수 입력 항목입니다.")));
		}

		@GetMapping("/test/errors/reservation-inventory-busy")
		void reservationInventoryBusy() {
			throw new CoreException(ErrorType.RESERVATION_INVENTORY_BUSY);
		}

		@GetMapping("/test/errors/reservation-conflict")
		void reservationConflict() {
			throw new CoreException(ErrorType.RESERVATION_CONFLICT);
		}

		@GetMapping("/test/errors/typed/{id}")
		void getByLongId(
			@PathVariable
			Long id) {}

		@GetMapping("/test/errors/uuid/{id}")
		void getByUuid(
			@PathVariable
			UUID id) {}

		@GetMapping("/test/errors/undeclared/{id}")
		void getWithUndeclaredPathVariable(
			@PathVariable("other")
			Long other) {}

		@PostMapping("/test/errors/validation/ordinary")
		void ordinaryValidation(
			@Valid
			@RequestBody
			HarmlessValidationRequest request) {}
	}

	private record HarmlessValidationRequest(
		@Size(min = 32) String displayName) {
	}
}
