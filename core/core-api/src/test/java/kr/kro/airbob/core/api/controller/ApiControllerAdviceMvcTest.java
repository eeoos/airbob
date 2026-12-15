package kr.kro.airbob.core.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.api.config.RequestBodyJsonHttpMessageConverter;
import kr.kro.airbob.core.domain.payment.PaymentOperationInvariantViolationException;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.response.ApiResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class ApiControllerAdviceMvcTest {

	private static final String SENSITIVE_PROVIDER_DETAIL = "provider_response=secret-payment-key-and-raw-body";
	private static final String HARMLESS_REJECTED_VALUE = "ordinary-visible-value";

	private MockMvc mockMvc;
	private Logger adviceLogger;
	private ListAppender<ILoggingEvent> logs;

	@BeforeEach
	void setUp() {
		// 운영과 같은 순서: JSON 본문 읽기는 엄격 변환기, 응답 쓰기는 공유 매퍼 변환기
		JsonMapper sharedMapper = JsonMapper.builderWithJackson2Defaults()
			.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
		mockMvc = MockMvcBuilders.standaloneSetup(new FailureController())
			.setControllerAdvice(new ApiControllerAdvice())
			.setMessageConverters(RequestBodyJsonHttpMessageConverter.from(sharedMapper),
				new JacksonJsonHttpMessageConverter(sharedMapper))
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
	@DisplayName("없는 자원 404 로그는 결제 키 같은 값이 섞일 수 있는 경로를 남기지 않는다")
	void omitsPathInNoResourceLog() {
		String paymentKey = "tk_x2_secret_payment_key";

		ResponseEntity<ApiResponse<?>> response = new ApiControllerAdvice().handleNoResourceFoundException(
			new NoResourceFoundException(HttpMethod.GET, "/api/v1/payments%3Bv=1/" + paymentKey + "/",
				"api/v1/payments;v=1/" + paymentKey));

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.isEqualTo("No Resource Found");
	}

	@Test
	@DisplayName("매핑이 없는 요청의 404 로그도 경로를 남기지 않는다")
	void omitsPathInNoHandlerLogThroughMvc() throws Exception {
		String paymentKey = "tk_x2_secret_payment_key";

		mockMvc.perform(get(URI.create("/api/v1/%70ayments/" + paymentKey + "/")))
			.andExpect(status().isNotFound());

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.isEqualTo("No Handler Found: method=GET");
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
	@DisplayName("입력 검증 오류는 error.data에 JSON 이름과 사유만 담고 거절 값은 응답·로그 어디에도 남기지 않는다")
	void returnsFieldAndReasonWithoutRejectedValueForValidation(
		CapturedOutput output) throws Exception {
		mockMvc.perform(post("/test/errors/validation/ordinary")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"display_name":"%s"}
				""".formatted(HARMLESS_REJECTED_VALUE)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.result").value("ERROR"))
			.andExpect(jsonPath("$.error.code").value("C001"))
			.andExpect(jsonPath("$.error.data.length()").value(1))
			.andExpect(jsonPath("$.error.data[0].field").value("display_name"))
			.andExpect(jsonPath("$.error.data[0].reason").value("32자 이상 64자 이하여야 합니다."))
			.andExpect(jsonPath("$.error.data[0].value").doesNotExist())
			.andExpect(content().string(not(containsString(HARMLESS_REJECTED_VALUE))));

		assertThat(output)
			.contains("fields=[display_name]")
			.contains("constraints=[Size]")
			.doesNotContain(HARMLESS_REJECTED_VALUE);
		assertThat(logs.list).extracting(ILoggingEvent::getLevel).containsExactly(Level.INFO);
	}

	@Test
	@DisplayName("본문 검증 오류는 중첩·목록 필드도 JSON 이름으로, 필드마다 한 항목을 이름 순으로 담고 Accept-Language가 영어여도 한국어 사유로 응답한다")
	void writesJsonNamesAndKoreanReasonsRegardlessOfAcceptLanguage() throws Exception {
		mockMvc.perform(post("/test/errors/validation/nested")
			.header("Accept-Language", "en-US")
			.contentType(MediaType.APPLICATION_JSON)
			.content("""
				{"nick_name":"%s","address_info":{"postal_code":""},"amenity_infos":[{"count":null},null]}
				""".formatted(" ".repeat(21))))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s","data":[
				{"field":"address_info.postal_code","reason":"공백일 수 없습니다."},
				{"field":"amenity_infos[0].count","reason":"필수 입력 항목입니다."},
				{"field":"amenity_infos[1]","reason":"필수 입력 항목입니다."},
				{"field":"nick_name","reason":"공백일 수 없습니다."}]}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage()), true));
	}

	@Test
	@DisplayName("쿼리 바인딩에 형 오류가 있으면 400(C004)과 형 오류 필드만 기대한 형 사유로 응답하고 검증 위반은 담지 않는다")
	void answersQueryBindingFailuresWithTypeErrorsOnly() throws Exception {
		mockMvc.perform(get("/test/errors/query").param("minPrice", HARMLESS_REJECTED_VALUE).param("maxPrice", "-1"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C004","message":"%s","data":[
				{"field":"minPrice","reason":"정수여야 합니다."}]}}
				""".formatted(ErrorType.INVALID_TYPE_VALUE.getMessage()), true));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains("minPrice").doesNotContain(HARMLESS_REJECTED_VALUE);
		});
	}

	@Test
	@DisplayName("쿼리 바인딩의 검증 위반은 400(C001)과 쿼리 이름 그대로의 필드 목록으로 응답한다")
	void answersQueryValidationFailuresWithParameterNames() throws Exception {
		mockMvc.perform(get("/test/errors/query").param("minPrice", "5").param("maxPrice", "-1"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s","data":[
				{"field":"maxPrice","reason":"0 이상이어야 합니다."},
				{"field":"validPriceRange","reason":"최대 가격은 최소 가격 이상이어야 합니다."}]}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage()), true));
	}

	@Test
	void unsupportedHttpMethodsReturn405AndTheAllowedMethods() throws Exception {
		mockMvc.perform(post("/test/errors/success"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(header().string("Allow", containsString("GET")))
			.andExpect(jsonPath("$.error.code").value("C002"));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("requestsMissingRequiredInputs")
	@DisplayName("필수 쿼리·헤더·파트·쿠키가 빠지면 400(C001)과 그 이름 한 항목을 필수 입력 사유로 응답한다")
	void namesMissingRequiredInputs(RequestBuilder request, String name) throws Exception {
		mockMvc.perform(request)
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s","data":[
				{"field":"%s","reason":"필수 입력 항목입니다."}]}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage(), name), true));

		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains(name);
		});
	}

	static Stream<Arguments> requestsMissingRequiredInputs() {
		return Stream.of(
			Arguments.of(get("/test/errors/required-query"), "accommodationId"),
			Arguments.of(post("/test/errors/required-header"), "Idempotency-Key"),
			Arguments.of(multipart("/test/errors/required-part"), "images"),
			Arguments.of(get("/test/errors/required-cookie"), "SESSION_ID"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unreadableParameters")
	@DisplayName("경로·쿼리 값을 그 형으로 읽지 못하면 400(C004)과 매개변수 이름·기대한 형 사유로 응답한다")
	void namesUnreadableParameters(String uri, String name, String reason) throws Exception {
		mockMvc.perform(get(URI.create(uri)))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C004","message":"%s","data":[
				{"field":"%s","reason":"%s"}]}}
				""".formatted(ErrorType.INVALID_TYPE_VALUE.getMessage(), name, reason), true));
	}

	static Stream<Arguments> unreadableParameters() {
		return Stream.of(
			Arguments.of("/test/errors/typed/abc", "id", "정수여야 합니다."),
			Arguments.of("/test/errors/typed/9223372036854775808", "id", "정수여야 합니다."),
			Arguments.of("/test/errors/uuid/not-a-uuid", "id", "UUID 형식이어야 합니다."),
			Arguments.of("/test/errors/required-query?accommodationId=1.5", "accommodationId", "정수여야 합니다."),
			Arguments.of("/test/errors/sorted?sortType=OLDEST", "sortType", "다음 중 하나여야 합니다: LATEST, RATING_DESC"));
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("unreadableBodyValues")
	@DisplayName("본문 값을 그 필드의 형으로 읽지 못하면 400(C004)과 중첩·목록 JSON 경로의 field, 기대한 형을 적은 사유 한 항목으로 답한다")
	void answersUnreadableBodyValuesWithTheirJsonPath(String body, String field, String reason) throws Exception {
		mockMvc.perform(post("/test/errors/validation/nested").contentType(MediaType.APPLICATION_JSON).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(content().json(
				"""
					{"result":"ERROR","data":null,"error":{"code":"C004","message":"%s","data":[{"field":"%s","reason":"%s"}]}}
					"""
					.formatted(ErrorType.INVALID_TYPE_VALUE.getMessage(), field, reason),
				true));
	}

	static Stream<Arguments> unreadableBodyValues() {
		String integer = "-2147483648 이상 2147483647 이하의 정수여야 합니다.";
		return Stream.of(
			Arguments.of("{\"address_info\":\"서울\"}", "address_info", "객체여야 합니다."),
			Arguments.of("{\"amenity_infos\":{\"count\":1}}", "amenity_infos", "배열이어야 합니다."),
			Arguments.of("{\"amenity_infos\":[\"WIFI\"]}", "amenity_infos[0]", "객체여야 합니다."),
			Arguments.of("{\"amenity_infos\":[{\"count\":1},{\"count\":1.5}]}", "amenity_infos[1].count", integer),
			Arguments.of("{\"amenity_infos\":[{\"count\":2147483648}]}", "amenity_infos[0].count", integer),
			Arguments.of("{\"amenity_infos\":[{\"count\":\"\"}]}", "amenity_infos[0].count", integer),
			Arguments.of("{\"address_info\":{\"postal_code\":[\"04524\"]}}", "address_info.postal_code", "문자열이어야 합니다."),
			Arguments.of("{\"nick_name\":{}}", "nick_name", "문자열이어야 합니다."));
	}

	@Test
	@DisplayName("등록되지 않은 필드는 400(C001)과 등록된 부모 이름 뒤에 보낸 키를 이은 field로 답하고 보낸 키는 로그에 남기지 않는다")
	void answersUnknownFieldsWithTheKeyAsSentWithoutLoggingIt() throws Exception {
		String key = "x2_unknown_key";

		mockMvc.perform(post("/test/errors/validation/nested").contentType(MediaType.APPLICATION_JSON)
			.content("{\"amenity_infos\":[{\"count\":1,\"" + key + "\":1}]}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s",
				"data":[{"field":"amenity_infos[0].%s","reason":"등록되지 않은 필드입니다."}]}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage(), key), true));

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.isEqualTo("Unknown JSON body property under 'amenity_infos[0]'");
	}

	@Test
	@DisplayName("읽지 못한 본문 값은 로그에 남기지 않고 등록된 이름의 경로와 기대한 형만 남긴다")
	void logsUnreadableBodyValuesWithoutTheValue() throws Exception {
		mockMvc.perform(post("/test/errors/validation/nested").contentType(MediaType.APPLICATION_JSON)
			.content("{\"amenity_infos\":[{\"count\":\"" + HARMLESS_REJECTED_VALUE + "\"}]}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().string(not(containsString(HARMLESS_REJECTED_VALUE))));

		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.isEqualTo("Unreadable JSON body value: field=amenity_infos[0].count, type=Integer");
	}

	@Test
	@DisplayName("중첩 깊이는 Jackson 기본 한도 500까지 읽고 501이면 500이 아니라 400(C001)이며 error.data는 null이다")
	void readsNestingUpToTheDefaultDepthLimit() throws Exception {
		mockMvc.perform(post("/test/errors/tree").contentType(MediaType.APPLICATION_JSON).content(nested(500)))
			.andExpect(status().isOk());

		mockMvc.perform(post("/test/errors/tree").contentType(MediaType.APPLICATION_JSON).content(nested(501)))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s","data":null}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage()), true));
		assertThat(logs.list).singleElement().extracting(ILoggingEvent::getFormattedMessage)
			.isEqualTo("Malformed JSON request body: StreamConstraintsException");
	}

	@Test
	@DisplayName("숫자 토큰은 Jackson 기본 한도 1000자까지 읽어 범위 검사(400 C004)로 가고 1001자면 500이 아니라 400(C001)이며 error.data는 null이다")
	void readsNumberTokensUpToTheDefaultLengthLimit() throws Exception {
		mockMvc.perform(post("/test/errors/validation/nested").contentType(MediaType.APPLICATION_JSON)
			.content("{\"amenity_infos\":[{\"count\":" + "9".repeat(1000) + "}]}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C004"))
			.andExpect(jsonPath("$.error.data[0].field").value("amenity_infos[0].count"));

		mockMvc.perform(post("/test/errors/validation/nested").contentType(MediaType.APPLICATION_JSON)
			.content("{\"amenity_infos\":[{\"count\":" + "9".repeat(1001) + "}]}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"result":"ERROR","data":null,"error":{"code":"C001","message":"%s","data":null}}
				""".formatted(ErrorType.INVALID_INPUT_VALUE.getMessage()), true));
	}

	// 최상위 객체 하나와 그 안의 배열로 깊이를 맞춘 본문
	private static String nested(int depth) {
		return "{\"x\":" + "[".repeat(depth - 1) + "]".repeat(depth - 1) + "}";
	}

	@Test
	@DisplayName("경로 값의 형 오류는 400(C004)으로 응답하고 로그에는 매개변수 이름과 기대 형만 남기고 거절 값은 남기지 않는다")
	void logsTypeMismatchWithoutRejectedValue() throws Exception {
		mockMvc.perform(get("/test/errors/typed/{id}", "x2probe\nFORGED-LINE"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C004"))
			.andExpect(content().string(not(containsString("x2probe"))));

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
	@CsvSource({"/test/errors/typed/{id}, 정수여야 합니다.", "/test/errors/uuid/{id}, UUID 형식이어야 합니다."})
	@DisplayName("공백만 있어 변환 뒤 사라진 숫자·UUID 경로 값은 500 대신 400(C004)과 매개변수 이름으로 응답한다")
	void rejectsPathVariablesMissingAfterConversion(String path, String reason) throws Exception {
		mockMvc.perform(get(path, " "))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value("C004"))
			.andExpect(jsonPath("$.error.data.length()").value(1))
			.andExpect(jsonPath("$.error.data[0].field").value("id"))
			.andExpect(jsonPath("$.error.data[0].reason").value(reason));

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

		@GetMapping("/test/errors/required-query")
		void requiredQuery(
			@RequestParam
			Long accommodationId) {}

		@PostMapping("/test/errors/required-header")
		void requiredHeader(
			@RequestHeader("Idempotency-Key")
			String idempotencyKey) {}

		@PostMapping("/test/errors/required-part")
		void requiredPart(
			@RequestPart("images")
			List<MultipartFile> images) {}

		@GetMapping("/test/errors/required-cookie")
		void requiredCookie(
			@CookieValue("SESSION_ID")
			String session) {}

		@GetMapping("/test/errors/sorted")
		void sorted(
			@RequestParam
			Sort sortType) {}

		@GetMapping("/test/errors/undeclared/{id}")
		void getWithUndeclaredPathVariable(
			@PathVariable("other")
			Long other) {}

		@PostMapping("/test/errors/validation/ordinary")
		void ordinaryValidation(
			@Valid
			@RequestBody
			HarmlessValidationRequest request) {}

		@PostMapping("/test/errors/validation/nested")
		void nestedValidation(
			@Valid
			@RequestBody
			NestedValidationRequest request) {}

		@PostMapping("/test/errors/tree")
		void tree(
			@RequestBody
			JsonNode body) {}

		@GetMapping("/test/errors/query")
		void query(
			@Valid
			@ModelAttribute
			QueryForm form) {}
	}

	private record HarmlessValidationRequest(
		@Size(min = 32, max = 64) String displayName) {
	}

	private record NestedValidationRequest(
		@NotBlank @Size(max = 20) String nickName,
		@Valid AddressInfo addressInfo,
		List<@NotNull @Valid AmenityInfo> amenityInfos) {
	}

	private record AddressInfo(@NotBlank String postalCode) {
	}

	private record AmenityInfo(@NotNull Integer count) {
	}

	private enum Sort {
		LATEST,
		RATING_DESC
	}

	static class QueryForm {
		@Min(0)
		private Integer minPrice;
		@Min(0)
		private Integer maxPrice;

		public void setMinPrice(Integer minPrice) {
			this.minPrice = minPrice;
		}

		public void setMaxPrice(Integer maxPrice) {
			this.maxPrice = maxPrice;
		}

		@AssertTrue(message = "최대 가격은 최소 가격 이상이어야 합니다.")
		public boolean isValidPriceRange() {
			return minPrice == null || maxPrice == null || minPrice <= maxPrice;
		}
	}
}
