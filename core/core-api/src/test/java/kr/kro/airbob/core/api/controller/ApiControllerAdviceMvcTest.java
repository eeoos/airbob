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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.payment.PaymentOperationConflictException;
import kr.kro.airbob.core.domain.payment.PaymentOperationInvariantViolationException;
import kr.kro.airbob.core.domain.reservation.ReservationConflictException;
import kr.kro.airbob.core.domain.reservation.ReservationInventoryBusyException;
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
	@DisplayName("CoreException은 ErrorType의 상태·코드·메시지로 응답한다")
	void respondsWithTheErrorTypeOfACoreException() throws Exception {
		mockMvc.perform(get("/test/errors/core-client"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.error.code").value("W001"))
			.andExpect(jsonPath("$.error.status").value(404))
			.andExpect(jsonPath("$.error.message").value(ErrorType.WISHLIST_NOT_FOUND.getMessage()));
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
			.andExpect(jsonPath("$.success").value(false))
			.andExpect(jsonPath("$.error.code").value("C003"))
			.andExpect(jsonPath("$.error.status").value(500))
			.andExpect(content().string(not(containsString(SENSITIVE_PROVIDER_DETAIL))));

		assertThat(output).doesNotContain(SENSITIVE_PROVIDER_DETAIL);
	}

	@Test
	@DisplayName("이미 예약된 날짜는 409로 응답하고, 옛 예외도 클라이언트 오류처럼 INFO 한 줄만 남긴다")
	void mapsOccupiedReservationDatesToConflictAndLogsThemAtInfo() throws Exception {
		mockMvc.perform(get("/test/errors/reservation-conflict"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error.code").value("R002"))
			.andExpect(jsonPath("$.error.status").value(409));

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
			.andExpect(jsonPath("$.error.code").value("P006"))
			.andExpect(jsonPath("$.error.status").value(409));
	}

	@Test
	@DisplayName("필드 오류 data는 응답의 errors[]로 옮기고 INFO 한 줄에 함께 남긴다")
	void mapsFieldErrorDataToErrorsAndLogsIt() throws Exception {
		mockMvc.perform(get("/test/errors/publishing-field"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("A009"))
			.andExpect(jsonPath("$.error.status").value(400))
			.andExpect(jsonPath("$.error.errors[0].field").value("title"))
			.andExpect(jsonPath("$.error.errors[0].value").value("N/A"))
			.andExpect(jsonPath("$.error.errors[0].reason").value("title은(는) 필수 입력 항목입니다."));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains("A009").contains("title");
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	@Test
	void mapsInventoryContentionToRetryableBusyWithoutLeakingDatabaseCause(
		CapturedOutput output) throws Exception {
		mockMvc.perform(get("/test/errors/reservation-inventory-busy"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string("Retry-After", "1"))
			.andExpect(jsonPath("$.error.code").value("R025"))
			.andExpect(jsonPath("$.error.status").value(503))
			.andExpect(content().string(not(containsString(SENSITIVE_PROVIDER_DETAIL))));

		assertThat(output)
			.doesNotContain("R025")
			.doesNotContain(SENSITIVE_PROVIDER_DETAIL);
	}

	@Test
	void preservesUsefulMetadataForOrdinaryValidationWithoutLoggingRejectedValue(
		CapturedOutput output) throws Exception {
		mockMvc.perform(post("/test/errors/validation/ordinary")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"displayName":"%s"}
				""".formatted(HARMLESS_REJECTED_VALUE)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.errors[0].field").value("displayName"))
			.andExpect(jsonPath("$.error.errors[0].value").value(HARMLESS_REJECTED_VALUE))
			.andExpect(jsonPath("$.error.errors[0].reason").isNotEmpty());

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
			.andExpect(jsonPath("$.error.code").value("C002"))
			.andExpect(jsonPath("$.error.status").value(405));
	}

	@Test
	void unsupportedResponseMediaTypeReturns406() throws Exception {
		mockMvc.perform(get("/test/errors/success").accept(MediaType.TEXT_PLAIN))
			.andExpect(status().isNotAcceptable());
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
			throw new PaymentOperationConflictException();
		}

		@GetMapping("/test/errors/publishing-field")
		void publishingField() {
			throw new CoreException(ErrorType.PUBLISHING_VALIDATION_FAILED,
				new ErrorField("title", "title은(는) 필수 입력 항목입니다."));
		}

		@GetMapping("/test/errors/reservation-inventory-busy")
		void reservationInventoryBusy() {
			throw new ReservationInventoryBusyException(
				new IllegalStateException(SENSITIVE_PROVIDER_DETAIL));
		}

		@GetMapping("/test/errors/reservation-conflict")
		void reservationConflict() {
			throw new ReservationConflictException();
		}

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
