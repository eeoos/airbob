package kr.kro.airbob.core.support.cursor.util;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.support.cursor.dto.CursorPayload;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
public class CursorEncoder {

	private final ObjectMapper objectMapper;

	public String encode(CursorPayload cursor) {
		if (cursor == null) {
			return null;
		}

		try {
			cursor.validate();
			String json = objectMapper.writeValueAsString(cursor);
			return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
		} catch (JacksonException | IllegalArgumentException exception) {
			throw new CoreException(ErrorType.CURSOR_ENCODING_ERROR, exception);
		}
	}
}
