package kr.kro.airbob.core.domain.accommodation.port;

import java.time.LocalTime;

/**
 * 숙소 예약 가능일 조회
 * reservation이 구현하므로 accommodation은 예약 기간 정책과 재고에 의존하지 않음
 */
public interface AccommodationAvailabilityReader {

	/**
	 * 숙소 시간대 기준 현재 예약 가능 기간과, 그 기간 안에서 지금 예약할 수 없는 날짜 구간
	 * 현지 체크인 시각이 지난 오늘 밤도 예약할 수 없는 구간
	 */
	AccommodationAvailability readAvailability(Long accommodationId, String timeZoneId, LocalTime checkInTime);
}
