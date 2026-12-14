package kr.kro.airbob.core.api.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.core.ResolvableType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * JSON 요청 본문 읽기 전용 변환기
 * 응답은 쓰지 않음, 응답 쓰기는 Boot 기본 JSON 변환기와 공유 JsonMapper 빈 담당
 * 읽기 매퍼는 공유 매퍼의 이름 규칙·모듈을 이어받고 아래 엄격 설정만 더한 사본
 * 공유 매퍼(Elasticsearch 클라이언트, 숙소 상세 캐시, 커서, 필터 응답)의 읽기는 그대로
 * Content-Type의 charset은 없음과 UTF-8(별칭 포함)만 받고 그 밖은 본문을 읽기 전에 415(C011)
 * 선언한 charset으로 다시 해석해 값이 바뀌던 경로(UTF-8 café를 ISO-8859-1로 선언하면 cafÃ©) 차단
 * canRead로 거절하면 뒤의 공유 매퍼 변환기가 선언한 charset으로 읽으므로 읽기 단계에서 거절
 * 본문이 1MiB를 넘으면 해석 전에 413(C012)
 * Content-Length가 한도를 넘으면 그 값으로 판정, 없으면(chunked) 한도+1바이트까지 읽어 판정
 * 한도 안의 본문은 바이트가 UTF-8인지 해석 전에 검사, 아니면 읽기 실패(400 C001, error.data null)
 * UTF-8 검사는 0x00 바이트도 거절(BOM 없는 UTF-16·UTF-32의 자동 감지 차단)
 * UTF-8 BOM(EF BB BF)은 유효한 UTF-8이라 통과, Jackson이 건너뜀
 * 이 변환기 앞에서 Spring이 빈 본문인지 보려고 첫 1바이트는 읽음(Expect: 100-continue면 100 응답 뒤 본문을 받음)
 * 변환기는 핸들러를 찾고 Content-Type으로 고른 뒤 본문 인자를 읽을 때 불림
 * 그래서 순서는 인증(401) → 관리자(403) → 405 → 415(JSON이 아닌 형식, UTF-8이 아닌 charset) → 413 → UTF-8 검사·본문 해석 → 필드 검증
 */
public class RequestBodyJsonHttpMessageConverter extends JacksonJsonHttpMessageConverter {

	public static final int MAX_BODY_BYTES = 1024 * 1024;

	private RequestBodyJsonHttpMessageConverter(JsonMapper strictMapper) {
		super(strictMapper);
	}

	/**
	 * 공유 매퍼에 엄격 설정을 더한 읽기 매퍼의 변환기
	 * 거절: 첫 값 뒤의 내용, 한 객체의 같은 키, 등록되지 않은 필드, 목록 자리의 값 하나
	 * 거절: 정수 자리의 소수·지수·문자열·불리언, 문자열 자리의 숫자·불리언, 불리언 자리의 숫자·문자열
	 * 거절: 문자열이 아닌 자리의 빈 문자열·공백 문자열(null로 바꾸지 않음)
	 * 시각·날짜·시간·UUID·enum의 표기는 StrictJsonValueModule
	 * 표준 밖 문법(주석, 작은따옴표, 끝 쉼표, NaN, 앞자리 0)은 Jackson 기본값 그대로 거절
	 * 중첩 깊이(500)·숫자 길이(1000자) 한도도 Jackson 기본값
	 */
	public static RequestBodyJsonHttpMessageConverter from(JsonMapper sharedMapper) {
		return new RequestBodyJsonHttpMessageConverter(sharedMapper.rebuild()
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.disable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
			.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
			.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
			.withCoercionConfigDefaults(config -> config.setAcceptBlankAsEmpty(false)
				.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
			.withCoercionConfig(LogicalType.Textual, config -> config
				.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
				.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
				.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
			.withCoercionConfig(LogicalType.Integer, config -> config
				.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
				.setCoercion(CoercionInputShape.String, CoercionAction.Fail)
				.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
			.withCoercionConfig(LogicalType.Boolean, config -> config
				.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
				.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
				.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
			.addModule(new StrictJsonValueModule())
			.build());
	}

	@Override
	public Object read(ResolvableType type, HttpInputMessage inputMessage, Map<String, Object> hints)
		throws IOException {
		return super.read(type, readWithinLimit(inputMessage), hints);
	}

	@Override
	protected Object readInternal(Class<?> clazz, HttpInputMessage inputMessage) throws IOException {
		return super.readInternal(clazz, readWithinLimit(inputMessage));
	}

	@Override
	public boolean canWrite(Class<?> clazz, MediaType mediaType) {
		return false;
	}

	@Override
	public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
		return false;
	}

	// 한도 안의 UTF-8 본문을 메모리에 읽어 둔 입력
	// UTF-8이 아닌 charset 선언이면 읽지 않고 415, 한도를 넘으면 해석하지 않고 413, UTF-8이 아니면 해석하지 않고 읽기 실패
	private static HttpInputMessage readWithinLimit(HttpInputMessage inputMessage) throws IOException {
		HttpHeaders headers = inputMessage.getHeaders();
		if (!declaresUtf8OrNoCharset(headers.getContentType())) {
			throw new CoreException(ErrorType.UNSUPPORTED_MEDIA_TYPE);
		}
		if (headers.getContentLength() > MAX_BODY_BYTES) {
			throw new CoreException(ErrorType.REQUEST_BODY_TOO_LARGE);
		}
		byte[] body = inputMessage.getBody().readNBytes(MAX_BODY_BYTES + 1);
		if (body.length > MAX_BODY_BYTES) {
			throw new CoreException(ErrorType.REQUEST_BODY_TOO_LARGE);
		}
		if (!isUtf8(body)) {
			throw new HttpMessageNotReadableException("Request body is not valid UTF-8", inputMessage);
		}
		return new BufferedInputMessage(headers, body);
	}

	// charset 별칭(utf-8, UTF8 등)은 같은 Charset으로 해석돼 UTF-8과 같음
	private static boolean declaresUtf8OrNoCharset(MediaType contentType) {
		return contentType == null || contentType.getCharset() == null
			|| StandardCharsets.UTF_8.equals(contentType.getCharset());
	}

	// 0x00이 없고 잘못된 UTF-8 바이트(과잉 길이, 서로게이트, U+10FFFF 초과, 잘린 다중 바이트)가 없는 본문
	private static boolean isUtf8(byte[] body) {
		for (byte value : body) {
			if (value == 0) {
				return false;
			}
		}
		try {
			StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(body));
			return true;
		} catch (CharacterCodingException exception) {
			return false;
		}
	}

	private record BufferedInputMessage(HttpHeaders headers, byte[] body) implements HttpInputMessage {

		@Override
		public InputStream getBody() {
			return new ByteArrayInputStream(body);
		}

		@Override
		public HttpHeaders getHeaders() {
			return headers;
		}
	}
}
