package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 요청 본문 읽기 매퍼의 값 표기와 본문 크기 한도
 * 받는 표기와 거절하는 표기의 경계 사례, 거절은 형 불일치 예외(응답 400 C004)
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
	private static final int MAX = RequestBodyJsonHttpMessageConverter.MAX_BODY_BYTES;

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = {
		"2027-01-01T00:00:00Z|2027-01-01T00:00:00Z",
		"2027-01-01T09:00:00+09:00|2027-01-01T00:00:00Z",
		"2027-01-01T00:00:00-05:30|2027-01-01T05:30:00Z",
		"2027-01-01T00:00:00.1Z|2027-01-01T00:00:00.100Z",
		"2027-01-01T00:00:00.123456789Z|2027-01-01T00:00:00.123456789Z",
		"0999-12-31T23:59:59Z|0999-12-31T23:59:59Z"})
	@DisplayName("시각은 초까지 적고 소수 초 1~9자리를 붙일 수 있으며 Z 또는 ±HH:MM 오프셋이 있는 문자열을 받는다")
	void readsInstants(String text, String expected) {
		assertThat(read("{\"at\":\"" + text + "\"}").at()).isEqualTo(Instant.parse(expected));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1798761600", "1e300", "1798761600.5", "\"1798761600\"", "\"2027-01-01T00:00:00\"",
		"\"2027-01-01T00:00:00+0900\"", "\"2027-01-01T00:00:00+09\"", "\"2027-01-01T00:00:00Z[UTC]\"",
		"\"2027-01-01T00:00:00+09:00[Asia/Seoul]\"", "\"2027-01-01\"", "\"2027-01-01 00:00:00Z\"",
		"\"2027-01-01t00:00:00Z\"", "\"2027-01-01T00:00:00z\"", "\"2027-01-01T00:00Z\"",
		"\"2027-01-01T00:00:00.Z\"", "\"2027-01-01T00:00:00.0000000001Z\"", "\"2027-02-30T00:00:00Z\"",
		"\"2027-01-01T24:00:00Z\"", "\"2027-01-01T00:00:60Z\"", "\"2027-01-01T00:00:00+19:00\"",
		"\"+12027-01-01T00:00:00Z\"", "\" 2027-01-01T00:00:00Z\"", "\"\"", "\"  \"", "[2027,1,1]", "true", "{}"})
	@DisplayName("시각의 숫자(epoch·1e300 포함)·숫자 문자열과 오프셋·초·T·Z 표기가 다른 문자열, 없는 시각은 거절한다")
	void rejectsOtherInstantForms(String value) {
		assertRejected("{\"at\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"2027-01-10", "2028-02-29", "0001-01-01"})
	@DisplayName("날짜는 YYYY-MM-DD의 실제 날짜 문자열을 받는다")
	void readsDates(String text) {
		assertThat(read("{\"date\":\"" + text + "\"}").date()).isEqualTo(LocalDate.parse(text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"20270110", "\"20270110\"", "[2027,1,10]", "\"2027-1-5\"", "\"2027-02-30\"",
		"\"2027-02-29\"", "\"2027-01-10T10:00:00\"", "\"2027-01-10T23:00:00Z\"", "\"2027-01-10+09:00\"",
		"\"+2027-01-10\"", "\"2027/01/10\"", "\" 2027-01-10\"", "\"\""})
	@DisplayName("날짜의 숫자·배열·시각이 붙은 문자열·자릿수가 다른 표기·없는 날짜는 거절한다")
	void rejectsOtherDateForms(String value) {
		assertRejected("{\"date\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource({"15:00,15:00", "11:00:00,11:00", "00:00,00:00", "23:59:59,23:59:59"})
	@DisplayName("시간은 HH:mm 또는 HH:mm:ss 문자열을 받는다")
	void readsTimes(String text, String expected) {
		assertThat(read("{\"time\":\"" + text + "\"}").time()).isEqualTo(LocalTime.parse(expected));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1500", "[15,0]", "[]", "\"25:00\"", "\"24:00\"", "\"3:00\"", "\"15\"", "\"15:00:60\"",
		"\"15:00+09:00\"", "\"15:00:00.5\"", "\"3pm\"", "\"\""})
	@DisplayName("시간의 숫자·배열·범위 밖 값·한 자리 시·오프셋·소수 초는 거절한다")
	void rejectsOtherTimeForms(String value) {
		assertRejected("{\"time\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"123e4567-e89b-12d3-a456-426614174000", "123E4567-E89B-12D3-A456-426614174000"})
	@DisplayName("UUID는 8-4-4-4-12 꼴 16진수 문자열을 대소문자와 관계없이 받는다")
	void readsCanonicalUuids(String text) {
		assertThat(read("{\"id\":\"" + text + "\"}").id()).isEqualTo(UUID.fromString(text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"\"1-1-1-1-1\"", "\"123e4567e89b12d3a456426614174000\"",
		"\"{123e4567-e89b-12d3-a456-426614174000}\"", "\"Ej5FZ+ibEtOkVkJmFBdAAA==\"",
		"\"123e4567-e89b-12d3-a456-42661417400g\"", "\" 123e4567-e89b-12d3-a456-426614174000\"", "\"\"", "1"})
	@DisplayName("UUID의 짧은 표기·하이픈 없는 32자·중괄호·Base64·16진수 밖 문자는 다른 값으로 바꿔 받지 않고 거절한다")
	void rejectsOtherUuidForms(String value) {
		assertRejected("{\"id\":" + value + "}");
	}

	@Test
	@DisplayName("enum은 선언한 이름과 글자 그대로 같은 문자열만 받는다")
	void readsEnumNames() {
		assertThat(read("{\"role\":\"ADMIN\"}").role()).isEqualTo(Role.ADMIN);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"1", "0", "\"1\"", "1.0", "\"admin\"", "\" ADMIN \"", "\"ADMIN \"", "\"OWNER\"", "\"\"",
		"true", "[\"ADMIN\"]"})
	@DisplayName("enum의 숫자(선언 순서)·숫자 문자열·소문자·앞뒤 공백·없는 이름은 거절한다")
	void rejectsOtherEnumForms(String value) {
		assertRejected("{\"role\":" + value + "}");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = {"{\"count\":5.0}", "{\"count\":1e2}", "{\"count\":\"4\"}", "{\"count\":\" 4\"}",
		"{\"count\":true}", "{\"count\":\"\"}", "{\"name\":12345}", "{\"name\":1.5}", "{\"name\":false}",
		"{\"active\":\"true\"}", "{\"active\":1}", "{\"active\":\"\"}", "{\"names\":\"WIFI\"}",
		"{\"names\":{\"name\":\"WIFI\"}}"})
	@DisplayName("정수 자리의 소수·지수·문자열, 문자열 자리의 숫자·불리언, 불리언 자리의 숫자·문자열, 목록 자리의 값 하나는 거절한다")
	void rejectsScalarCoercions(String body) {
		assertRejected(body);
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

	@ParameterizedTest(name = "{0}")
	@MethodSource("nonUtf8Bodies")
	@DisplayName("UTF-8이 아닌 바이트가 든 본문(다른 인코딩, 과잉 길이·서로게이트·범위 밖·잘린 다중 바이트, 0x00)은 해석 전에 읽기 실패로 거절한다")
	void rejectsBodiesThatAreNotUtf8(String label, byte[] body) {
		assertThatThrownBy(() -> CONVERTER.read(ResolvableType.forClass(Values.class), message(body, -1), null))
			.isInstanceOf(HttpMessageNotReadableException.class);
	}

	static Stream<Arguments> nonUtf8Bodies() {
		String json = "{\"name\":\"a\"}";
		return Stream.of(
			Arguments.of("BOM 있는 UTF-16BE", concat(bytes(0xFE, 0xFF), json.getBytes(StandardCharsets.UTF_16BE))),
			Arguments.of("BOM 없는 UTF-16LE", json.getBytes(StandardCharsets.UTF_16LE)),
			Arguments.of("BOM 없는 UTF-32BE", json.getBytes(Charset.forName("UTF-32BE"))),
			Arguments.of("문자열 안의 과잉 길이 C0 AF", inName(bytes(0xC0, 0xAF))),
			Arguments.of("서로게이트 ED A0 80", inName(bytes(0xED, 0xA0, 0x80))),
			Arguments.of("U+10FFFF 초과 F4 90 80 80", inName(bytes(0xF4, 0x90, 0x80, 0x80))),
			Arguments.of("끝에서 잘린 다중 바이트", concat(json.getBytes(StandardCharsets.UTF_8), bytes(0xEA, 0xB0))),
			Arguments.of("문자열 밖의 0x00", concat(json.getBytes(StandardCharsets.UTF_8), bytes(0x00))));
	}

	@Test
	@DisplayName("한글·이모지가 든 UTF-8 본문은 그대로 읽는다")
	void readsUtf8Text() throws IOException {
		assertThat(CONVERTER.read(ResolvableType.forClass(Values.class),
			message("{\"name\":\"한글😀\"}".getBytes(StandardCharsets.UTF_8), -1), null))
			.isEqualTo(new Values(null, null, null, null, null, null, "한글😀", null, null));
	}

	@Test
	@DisplayName("UTF-8 BOM(EF BB BF)으로 시작하는 본문은 유효한 UTF-8이라 BOM을 건너뛰고 읽는다")
	void readsUtf8BodyStartingWithBom() throws IOException {
		assertThat(CONVERTER.read(ResolvableType.forClass(Values.class),
			message(concat(bytes(0xEF, 0xBB, 0xBF), "{\"name\":\"a\"}".getBytes(StandardCharsets.UTF_8)), -1), null))
			.isEqualTo(new Values(null, null, null, null, null, null, "a", null, null));
	}

	private static byte[] bytes(int... values) {
		byte[] bytes = new byte[values.length];
		for (int index = 0; index < values.length; index++) {
			bytes[index] = (byte)values[index];
		}
		return bytes;
	}

	private static byte[] concat(byte[] first, byte[] second) {
		byte[] joined = Arrays.copyOf(first, first.length + second.length);
		System.arraycopy(second, 0, joined, first.length, second.length);
		return joined;
	}

	// {"name":"a<바이트>b"}
	private static byte[] inName(byte[] invalid) {
		return concat(concat("{\"name\":\"a".getBytes(StandardCharsets.UTF_8), invalid),
			"b\"}".getBytes(StandardCharsets.UTF_8));
	}

	@Test
	@DisplayName("본문은 1MiB(1,048,576바이트)까지 해석하고 Content-Length 없이 1바이트라도 넘으면 해석 전에 413(C012)으로 거절한다")
	void readsBodiesUpToOneMebibyte() throws IOException {
		assertThat(CONVERTER.read(ResolvableType.forClass(Values.class), message(padded(MAX), -1), null))
			.isEqualTo(new Values(null, null, null, null, null, 1, null, null, null));

		assertThatThrownBy(() -> CONVERTER.read(ResolvableType.forClass(Values.class), message(padded(MAX + 1), -1),
			null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REQUEST_BODY_TOO_LARGE));
	}

	@Test
	@DisplayName("Content-Length가 1MiB를 넘으면 본문을 읽지 않고 413(C012)으로 거절한다")
	void rejectsDeclaredOversizedBodiesWithoutReadingThem() {
		HttpInputMessage unreadable = new HttpInputMessage() {
			@Override
			public InputStream getBody() {
				throw new AssertionError("body must not be read");
			}

			@Override
			public HttpHeaders getHeaders() {
				HttpHeaders headers = new HttpHeaders();
				headers.setContentLength(MAX + 1);
				return headers;
			}
		};

		assertThatThrownBy(() -> CONVERTER.read(ResolvableType.forClass(Values.class), unreadable, null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.REQUEST_BODY_TOO_LARGE));
	}

	@Test
	@DisplayName("UTF-8이 아닌 charset을 선언하면 Content-Length가 1MiB를 넘어도 본문을 읽지 않고 415(C011)로 거절한다")
	void rejectsNonUtf8CharsetBeforeSizeAndBody() {
		HttpInputMessage unreadable = new HttpInputMessage() {
			@Override
			public InputStream getBody() {
				throw new AssertionError("body must not be read");
			}

			@Override
			public HttpHeaders getHeaders() {
				HttpHeaders headers = new HttpHeaders();
				headers.setContentType(MediaType.parseMediaType("application/json;charset=ISO-8859-1"));
				headers.setContentLength(MAX + 1);
				return headers;
			}
		};

		assertThatThrownBy(() -> CONVERTER.read(ResolvableType.forClass(Values.class), unreadable, null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.UNSUPPORTED_MEDIA_TYPE));
	}

	// {"count":1} 뒤를 공백으로 채워 정확히 size바이트로 맞춘 본문
	private static byte[] padded(int size) {
		byte[] body = new byte[size];
		Arrays.fill(body, (byte)' ');
		byte[] json = "{\"count\":1}".getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(json, 0, body, 0, json.length);
		return body;
	}

	private static HttpInputMessage message(byte[] body, long contentLength) {
		MockHttpInputMessage message = new MockHttpInputMessage(body);
		message.getHeaders().setContentType(MediaType.APPLICATION_JSON);
		if (contentLength >= 0) {
			message.getHeaders().setContentLength(contentLength);
		}
		return message;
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
