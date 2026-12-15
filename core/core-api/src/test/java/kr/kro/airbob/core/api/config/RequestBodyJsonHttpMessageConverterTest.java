package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 요청 본문 읽기 매퍼의 값 표기
 * 받으면 값이 바뀌거나 조용히 빠지는 입력의 거절과 받는 표기, 거절은 형 불일치 예외(응답 400 C004)
 */
@DisplayName("JSON 요청 본문 읽기 매퍼")
class RequestBodyJsonHttpMessageConverterTest {

	// Boot가 application.yaml로 만드는 공유 매퍼와 같은 읽기 설정
	private static final JsonMapper SHARED_MAPPER = JsonMapper.builderWithJackson2Defaults()
		.propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
		.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
		.build();
	private static final RequestBodyJsonHttpMessageConverter CONVERTER = RequestBodyJsonHttpMessageConverter.from(
		SHARED_MAPPER);
	private static final JsonMapper MAPPER = CONVERTER.getMapper();

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"{\"count\":5.9}", "{\"count\":5.0}", "{\"count\":1e2}",
		"{\"count\":\"4.7\"}", "{\"count\":\"0x10\"}", "{\"count\":\"1 2\"}", "{\"count\":true}"})
	@DisplayName("정수 자리의 소수·지수와 정수로 읽히지 않는 값은 다른 정수로 바꿔 받지 않고 거절한다")
	void rejectsValuesThatAreNotIntegers(String body) {
		assertRejected(body);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"count", "active"})
	@DisplayName("정수·불리언 자리의 문자열 \"null\"(앞뒤 공백 포함)은 생략(null)으로 바꾸지 않고 거절하고 JSON null은 그대로 읽는다")
	void rejectsNullTextOutsideStrings(String field) {
		assertRejected("{\"" + field + "\":\"null\"}");
		assertRejected("{\"" + field + "\":\" null \"}");
		assertThat(read("{\"" + field + "\":null}")).isEqualTo(read("{}"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"2", "-1", "1", "0"})
	@DisplayName("불리언 자리의 숫자는 0이 아니면 모두 true로 읽지 않고 거절한다")
	void rejectsNumbersForBooleans(String value) {
		assertRejected("{\"active\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"count", "active", "at", "date", "time", "id", "role", "names"})
	@DisplayName("문자열이 아닌 자리의 빈 문자열과 공백 문자열은 생략(null)으로 바꾸지 않고 거절한다")
	void rejectsBlankStringsOutsideStrings(String field) {
		assertRejected("{\"" + field + "\":\"\"}");
		assertRejected("{\"" + field + "\":\"  \"}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1", "0", "\"1\"", "1.0", "\"admin\"", "\"OWNER\"", "true", "[\"ADMIN\"]"})
	@DisplayName("enum의 숫자(선언 순서)·숫자 문자열·소문자·없는 이름은 거절한다")
	void rejectsEnumValuesOtherThanNames(String value) {
		assertRejected("{\"role\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"20270110", "\"20270110\"", "\"2027-1-5\"", "\"2027-02-30\"", "\"2027-01-10T10:00:00\"",
		"\"2027-01-10T15:00:00.000Z\"", "\"2027-01-10+09:00\""})
	@DisplayName("날짜의 숫자·시각이 붙은 문자열(시각을 버리고 날짜만 읽지 않음)·자릿수가 다른 표기·없는 날짜는 거절한다")
	void rejectsOtherDates(String value) {
		assertRejected("{\"date\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1500", "\"24:00\"", "\"25:00\"", "\"3:00\"", "\"15\"",
		"\"15:00+09:00\""})
	@DisplayName("시간의 숫자·24:00(00:00으로 바꾸지 않음)·범위 밖 값·한 자리 시·오프셋은 거절한다")
	void rejectsOtherTimes(String value) {
		assertRejected("{\"time\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"\"2027-01-01T00:00:00\"", "\"2027-01-01\"", "\"2027-01-01T00:00:00+0900\"",
		"\"2027-02-30T00:00:00Z\"", "\"2027-01-01 00:00:00Z\"", "true"})
	@DisplayName("시각의 오프셋 없는 문자열·날짜만 있는 문자열·콜론 없는 오프셋·없는 날짜는 거절한다")
	void rejectsOtherInstants(String value) {
		assertRejected("{\"at\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"\"1-1-1-1-1\"", "\"123e4567e89b12d3a456426614174000\"",
		"\"{123e4567-e89b-12d3-a456-426614174000}\"", "\"123e4567-e89b-12d3-a456-42661417400g\"", "1"})
	@DisplayName("UUID의 짧은 표기·하이픈 없는 32자·중괄호·16진수 밖 문자는 다른 값으로 바꿔 받지 않고 거절한다")
	void rejectsOtherUuids(String value) {
		assertRejected("{\"id\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"{\"names\":\"WIFI\"}", "{\"names\":{\"name\":\"WIFI\"}}", "{\"name\":[\"a\"]}",
		"{\"name\":{}}", "{\"active\":\"no\"}"})
	@DisplayName("목록 자리의 값 하나, 문자열 자리의 배열·객체, 불리언으로 읽히지 않는 문자열은 거절한다")
	void rejectsOtherShapes(String body) {
		assertRejected(body);
	}

	@Test
	@DisplayName("문서의 형식으로 보낸 값은 그대로 읽는다")
	void readsDocumentedForms() {
		assertThat(read("""
			{"at":"2027-01-01T09:00:00.123456789+09:00","date":"2028-02-29","time":"15:00:30",
			"id":"123E4567-E89B-12D3-A456-426614174000","role":"ADMIN","count":4,"name":" a ","active":true,
			"names":["WIFI"]}""")).isEqualTo(new Values(Instant.parse("2027-01-01T00:00:00.123456789Z"),
			LocalDate.of(2028, 2, 29), LocalTime.of(15, 0, 30), UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
			Role.ADMIN, 4, " a ", true, List.of("WIFI")));
	}

	@Test
	@DisplayName("같은 뜻으로 읽히는 표기(숫자 문자열, 문자열 자리의 숫자, 불리언 자리의 문자열, 앞뒤 공백, epoch 초)는 그 값으로 받는다")
	void readsOtherFormsOfTheSameValue() {
		assertThat(read("""
			{"at":1798761600,"date":" 2027-01-10 ","time":" 15:00 ","role":" ADMIN ","count":" 4 ","name":123,
			"active":"true"}""")).isEqualTo(new Values(Instant.parse("2027-01-01T00:00:00Z"), LocalDate.of(2027, 1, 10),
			LocalTime.of(15, 0), null, Role.ADMIN, 4, "123", true, null));
	}

	@Test
	@DisplayName("문자열 자리의 빈 문자열은 null로 바꾸지 않고 빈 문자열 그대로 받는다")
	void keepsEmptyStrings() {
		assertThat(read("{\"name\":\"\"}").name()).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"{\"name\":\"a\"} {}", "{\"name\":\"a\"}x", "{\"name\":\"a\",\"name\":\"b\"}",
		"{\"name\":\"a\",}", "{'name':'a'}", "{\"count\":05}", "{\"count\":NaN}", "{/* c */}"})
	@DisplayName("뒤에 붙은 내용·같은 키·표준 밖 문법은 토큰을 읽는 단계에서 거절한다")
	void rejectsSyntaxOutsideStandardJson(String body) {
		assertThatThrownBy(() -> MAPPER.readValue(body, Values.class)).isInstanceOfAny(StreamReadException.class,
			MismatchedInputException.class);
	}

	@Test
	@DisplayName("응답은 쓰지 않고 공유 매퍼의 읽기 설정은 바꾸지 않는다")
	void writesNothingAndLeavesTheSharedMapperAlone() {
		assertThat(CONVERTER.canRead(Values.class, MediaType.APPLICATION_JSON)).isTrue();
		assertThat(CONVERTER.canWrite(Values.class, MediaType.APPLICATION_JSON)).isFalse();
		assertThat(SHARED_MAPPER.readValue("{\"count\":5.9,\"names\":\"WIFI\",\"unknown\":1}", Values.class))
			.isEqualTo(new Values(null, null, null, null, null, 5, null, null, List.of("WIFI")));
	}

	@Test
	@DisplayName("UTF-8이 아닌 charset을 선언하면 본문을 읽지 않고 415(C011)로 거절한다")
	void rejectsNonUtf8CharsetBeforeReadingBody() {
		HttpInputMessage unreadable = new HttpInputMessage() {
			@Override
			public InputStream getBody() {
				throw new AssertionError("body must not be read");
			}

			@Override
			public HttpHeaders getHeaders() {
				HttpHeaders headers = new HttpHeaders();
				headers.setContentType(MediaType.parseMediaType("application/json;charset=ISO-8859-1"));
				return headers;
			}
		};

		assertThatThrownBy(() -> CONVERTER.read(ResolvableType.forClass(Values.class), unreadable, null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.UNSUPPORTED_MEDIA_TYPE));
	}

	private static Values read(String body) {
		return MAPPER.readValue(body, Values.class);
	}

	private static void assertRejected(String body) {
		assertThatThrownBy(() -> MAPPER.readValue(body, Values.class)).isInstanceOf(MismatchedInputException.class);
	}

	private enum Role {
		MEMBER,
		ADMIN
	}

	private record Values(Instant at, LocalDate date, LocalTime time, UUID id, Role role, Integer count, String name,
		Boolean active, List<String> names) {
	}
}
