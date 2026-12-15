package kr.kro.airbob.core.support.cursor.dto;

import java.time.LocalDateTime;

public interface CursorPayload {

	// MySQL DATETIME(6)이 담는 마지막 시각, 더 작은 단위가 붙으면 드라이버의 반올림으로 10000년이 됨
	LocalDateTime MAX_BOUNDARY_TIME = LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_000);

	Long id();

	default void validate() {
		if (id() == null || id() < 1) {
			throw new IllegalArgumentException("커서 경계 값이 유효하지 않습니다.");
		}
	}

	// 음수 연도와 10000년 이후는 MySQL이 DATETIME으로 읽지 못해 조회가 500이 되므로 풀 수 없는 커서로 거절
	static void validateBoundaryTime(LocalDateTime boundaryTime) {
		if (boundaryTime == null || boundaryTime.getYear() < 0 || boundaryTime.isAfter(MAX_BOUNDARY_TIME)) {
			throw new IllegalArgumentException("커서 경계 값이 유효하지 않습니다.");
		}
	}
}
