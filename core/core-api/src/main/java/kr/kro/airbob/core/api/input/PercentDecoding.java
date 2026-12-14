package kr.kro.airbob.core.api.input;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 경로 조각·쿼리 문자열 원문의 퍼센트 인코딩 해석
 * 잘못된 %XX와 UTF-8이 아닌 바이트는 대체 문자로 바꿔 받지 않고 IllegalArgumentException
 */
final class PercentDecoding {

	private PercentDecoding() {}

	/**
	 * 경로 조각 원문의 값, +는 그대로
	 */
	static String decodePathSegment(String raw) {
		return decode(raw, false);
	}

	/**
	 * 쿼리 문자열의 이름별 값 목록(보낸 순서)
	 * &로 나눈 조각마다 첫 =의 앞이 이름, 뒤가 값이고 =가 없으면 빈 값
	 * 빈 조각(&&, 끝의 &)은 건너뜀, +는 공백(Tomcat의 쿼리 해석과 같음)
	 * 이름이 빈 조각(=x, =)은 Tomcat처럼 해석 실패(IllegalArgumentException)
	 */
	static Map<String, List<String>> decodeQuery(String rawQuery) {
		Map<String, List<String>> parameters = new LinkedHashMap<>();
		if (rawQuery == null || rawQuery.isEmpty()) {
			return parameters;
		}
		for (String piece : rawQuery.split("&", -1)) {
			if (piece.isEmpty()) {
				continue;
			}
			int separator = piece.indexOf('=');
			if (separator == 0) {
				throw new IllegalArgumentException("Missing parameter name");
			}
			String name = decode(separator < 0 ? piece : piece.substring(0, separator), true);
			String value = separator < 0 ? "" : decode(piece.substring(separator + 1), true);
			parameters.computeIfAbsent(name, key -> new ArrayList<>()).add(value);
		}
		return parameters;
	}

	private static String decode(String raw, boolean plusAsSpace) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream(raw.length());
		int index = 0;
		while (index < raw.length()) {
			char current = raw.charAt(index);
			if (current == '%') {
				if (index + 2 >= raw.length()) {
					throw new IllegalArgumentException("Incomplete percent encoding");
				}
				bytes.write(hexValue(raw.charAt(index + 1)) << 4 | hexValue(raw.charAt(index + 2)));
				index += 3;
			} else if (plusAsSpace && current == '+') {
				bytes.write(' ');
				index++;
			} else {
				int codePoint = raw.codePointAt(index);
				bytes.writeBytes(new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8));
				index += Character.charCount(codePoint);
			}
		}
		try {
			return StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(bytes.toByteArray()))
				.toString();
		} catch (CharacterCodingException exception) {
			throw new IllegalArgumentException("Not UTF-8", exception);
		}
	}

	// ASCII 16진 숫자 하나의 값(Character.digit은 전각 숫자도 받아 쓰지 않음)
	private static int hexValue(char digit) {
		if (digit >= '0' && digit <= '9') {
			return digit - '0';
		}
		if (digit >= 'a' && digit <= 'f') {
			return digit - 'a' + 10;
		}
		if (digit >= 'A' && digit <= 'F') {
			return digit - 'A' + 10;
		}
		throw new IllegalArgumentException("Invalid percent encoding");
	}
}
