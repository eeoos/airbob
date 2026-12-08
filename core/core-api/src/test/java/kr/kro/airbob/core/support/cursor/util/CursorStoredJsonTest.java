package kr.kro.airbob.core.support.cursor.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

import com.fasterxml.jackson.databind.ObjectMapper;

import kr.kro.airbob.core.support.cursor.dto.CouponCampaignCursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorPayload;
import kr.kro.airbob.core.support.cursor.dto.ReviewCursorData;

@Tag("context")
@JsonTest
@DisplayName("발급된 커서 JSON 호환 테스트")
class CursorStoredJsonTest {

	// 배포 전에 발급해 클라이언트가 들고 있는 커서를 배포 뒤 코드가 읽어야 하므로 운영 매퍼가 쓰던 값 고정
	// 2026-12-09 Jackson 2 운영 매퍼로 만든 값
	private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 8, 17, 8, 0, 0, 123_456_000);

	@Autowired
	private ObjectMapper objectMapper;

	@ParameterizedTest(name = "{0}")
	@MethodSource("issuedCursors")
	@DisplayName("운영 매퍼로 발급된 커서를 읽고 같은 값으로 발급한다")
	<T extends CursorPayload> void readsAndIssuesStoredCursor(
		String issuedCursor,
		Class<T> cursorType,
		T expected) {
		CursorEncoder encoder = new CursorEncoder(objectMapper);
		CursorDecoder decoder = new CursorDecoder(objectMapper);

		assertThat(decoder.decode(issuedCursor, cursorType)).isEqualTo(expected);
		assertThat(encoder.encode(expected)).isEqualTo(issuedCursor);
	}

	static Stream<Arguments> issuedCursors() {
		return Stream.of(
			// {"id":10,"last_created_at":"2026-08-17T08:00:00.123456"}
			Arguments.of(
				"eyJpZCI6MTAsImxhc3RfY3JlYXRlZF9hdCI6IjIwMjYtMDgtMTdUMDg6MDA6MDAuMTIzNDU2In0=",
				CursorData.class,
				new CursorData(10L, CREATED_AT)),
			// {"id":11,"last_created_at":"2026-08-17T08:00:00.123456","last_rating":5}
			Arguments.of(
				"eyJpZCI6MTEsImxhc3RfY3JlYXRlZF9hdCI6IjIwMjYtMDgtMTdUMDg6MDA6MDAuMTIzNDU2IiwibGFzdF9yYXRpbmciOjV9",
				ReviewCursorData.class,
				new ReviewCursorData(11L, CREATED_AT, 5)),
			// {"id":12,"last_issue_start_at":"2026-09-01T00:00:00"}
			Arguments.of(
				"eyJpZCI6MTIsImxhc3RfaXNzdWVfc3RhcnRfYXQiOiIyMDI2LTA5LTAxVDAwOjAwOjAwIn0=",
				CouponCampaignCursorData.class,
				new CouponCampaignCursorData(12L, LocalDateTime.of(2026, 9, 1, 0, 0))));
	}
}
