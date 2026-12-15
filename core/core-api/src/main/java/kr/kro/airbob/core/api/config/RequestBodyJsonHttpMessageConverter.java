package kr.kro.airbob.core.api.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.springframework.core.ResolvableType;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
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
 * Content-Type의 charset은 없음과 UTF-8(별칭 포함)만 받고 그 밖은 본문을 해석하기 전에 415(C011)
 * 선언한 charset으로 다시 해석해 값이 바뀌던 경로(UTF-8 café를 ISO-8859-1로 선언하면 cafÃ©) 차단
 * canRead로 거절하면 뒤의 공유 매퍼 변환기가 선언한 charset으로 읽으므로 읽기 단계에서 거절
 * 본문 크기는 앱 앞의 nginx가 제한
 */
public class RequestBodyJsonHttpMessageConverter extends JacksonJsonHttpMessageConverter {

	private RequestBodyJsonHttpMessageConverter(JsonMapper strictMapper) {
		super(strictMapper);
	}

	/**
	 * 공유 매퍼에 엄격 설정을 더한 읽기 매퍼의 변환기, Jackson이 제공하는 설정만 사용
	 * 막는 것은 받으면 값이 바뀌거나 조용히 빠지는 입력
	 * 등록되지 않은 필드(cancelAmount가 버려져 전액 취소), 같은 키(뒤 값이 이김), 첫 값 뒤의 내용
	 * 정수 자리의 소수·지수(5.9가 5), 문자열이 아닌 자리의 빈 문자열·공백 문자열(null이 되어 생략과 같아짐)
	 * 정수·불리언 자리의 문자열 "null"(null이 되어 생략과 같아짐), 불리언 자리의 숫자(0이 아니면 모두 true)
	 * 스칼라 사이의 변환을 끄고 문자열을 정수·불리언으로 읽는 것만 다시 허용("4", "true")
	 * enum 자리의 숫자(1이 ADMIN), 목록 자리의 값 하나(전체 교체)
	 * 시각이 붙은 날짜(UTC 15시를 보내면 한국 날짜와 하루 차이), 날짜 자리의 숫자, 24:00(00:00으로 바뀜), defaultLeniency(false)
	 * 같은 뜻으로 읽히는 표기(숫자 문자열, 문자열 자리의 숫자, enum·날짜의 앞뒤 공백 등)는 Jackson 기본값대로 받음
	 * 표준 밖 문법(주석, 작은따옴표, 끝 쉼표, NaN, 앞자리 0)은 Jackson 기본값 그대로 거절
	 * 중첩 깊이(500)·숫자 길이(1000자) 한도도 Jackson 기본값
	 */
	public static RequestBodyJsonHttpMessageConverter from(JsonMapper sharedMapper) {
		return new RequestBodyJsonHttpMessageConverter(sharedMapper.rebuild()
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.disable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, DeserializationFeature.ACCEPT_FLOAT_AS_INT)
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
			.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
			.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
			.withCoercionConfigDefaults(config -> config.setAcceptBlankAsEmpty(false)
				.setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail))
			.withCoercionConfig(LogicalType.Integer, config -> config
				.setCoercion(CoercionInputShape.String, CoercionAction.TryConvert))
			.withCoercionConfig(LogicalType.Boolean, config -> config
				.setCoercion(CoercionInputShape.String, CoercionAction.TryConvert))
			.defaultLeniency(false)
			.build());
	}

	@Override
	public Object read(ResolvableType type, HttpInputMessage inputMessage, Map<String, Object> hints)
		throws IOException {
		requireUtf8Charset(inputMessage);
		return super.read(type, inputMessage, hints);
	}

	@Override
	protected Object readInternal(Class<?> clazz, HttpInputMessage inputMessage) throws IOException {
		requireUtf8Charset(inputMessage);
		return super.readInternal(clazz, inputMessage);
	}

	@Override
	public boolean canWrite(Class<?> clazz, MediaType mediaType) {
		return false;
	}

	@Override
	public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
		return false;
	}

	// charset 별칭(utf-8, UTF8 등)은 같은 Charset으로 해석돼 UTF-8과 같음
	private static void requireUtf8Charset(HttpInputMessage inputMessage) {
		MediaType contentType = inputMessage.getHeaders().getContentType();
		if (contentType != null && contentType.getCharset() != null
			&& !StandardCharsets.UTF_8.equals(contentType.getCharset())) {
			throw new CoreException(ErrorType.UNSUPPORTED_MEDIA_TYPE);
		}
	}
}
