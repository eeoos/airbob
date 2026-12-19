package kr.kro.airbob.core.domain.reservation.policy;

import java.util.Map;
import java.util.Set;

/**
 * 숙박이 숙소 현지 예약 기간 안인 시간대 ID
 * checkInTodayByCutoff는 그중 체크인 날짜가 현지 오늘인 시간대를 같은 시점의 체크인 마감 기준별로 묶은 것
 */
public record StayTimeZones(
	Set<String> timeZoneIds,
	Map<CheckInCutoff, Set<String>> checkInTodayByCutoff) {

	public static final StayTimeZones NONE = new StayTimeZones(Set.of(), Map.of());

	public StayTimeZones {
		timeZoneIds = Set.copyOf(timeZoneIds);
		checkInTodayByCutoff = Map.copyOf(checkInTodayByCutoff);
	}
}
