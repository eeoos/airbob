package kr.kro.airbob.core.support.cursor.util;

import java.util.Base64;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.support.cursor.dto.CursorPayload;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class CursorDecoder {

	private final ObjectMapper objectMapper;

	public <T extends CursorPayload> T decode(
		String cursor,
		Class<T> cursorType) {
		if (cursor == null || cursor.isBlank()) {
			return null;
		}

		try {
			byte[] decoded = Base64.getDecoder().decode(cursor);
			T cursorData = objectMapper.readerFor(cursorType)
				.with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
				.with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
				// MVC 요청 호환용 단일 값 목록 허용(application.yaml)은 커서 형식에 적용하지 않음
				.without(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
				.readValue(decoded);
			if (cursorData == null) {
				throw new IllegalArgumentException("커서 데이터가 없습니다.");
			}
			cursorData.validate();
			return cursorData;
		} catch (JacksonException | IllegalArgumentException exception) {
			throw new CoreException(ErrorType.CURSOR_DECODING_ERROR, exception);
		}
	}
}
