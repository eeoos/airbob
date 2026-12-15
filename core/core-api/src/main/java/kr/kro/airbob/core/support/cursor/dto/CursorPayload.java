package kr.kro.airbob.core.support.cursor.dto;

import java.time.LocalDateTime;

public interface CursorPayload {

	Long id();

	default void validate() {
		if (id() == null || id() < 1) {
			throw new IllegalArgumentException("커서 경계 값이 유효하지 않습니다.");
		}
	}

	// DATETIME(6)이 담는 1000~9999년, 마이크로초까지의 시각만 받음
	// 벗어나면 드라이버가 MySQL에 없는 날짜(0년의 윤일, 반올림한 10000년)로 바꿔 조회가 500이 될 수 있음
	static void validateBoundaryTime(LocalDateTime boundaryTime) {
		if (boundaryTime == null || boundaryTime.getYear() < 1000 || boundaryTime.getYear() > 9999
			|| boundaryTime.getNano() % 1000 != 0) {
			throw new IllegalArgumentException("Invalid cursor boundary time");
		}
	}
}
