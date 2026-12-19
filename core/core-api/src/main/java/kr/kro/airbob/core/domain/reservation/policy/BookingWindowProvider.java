package kr.kro.airbob.core.domain.reservation.policy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Component;

@Component
public class BookingWindowProvider {
	private static final List<ZoneId> AVAILABLE_TIME_ZONES = ZoneId.getAvailableZoneIds().stream()
		.map(ZoneId::of)
		.toList();

	private final Clock clock;

	public BookingWindowProvider(Clock clock) {
		this.clock = clock;
	}

	public BookingWindow currentFor(String timeZoneId) {
		return currentFor(timeZoneId, clock.instant());
	}

	public BookingWindow currentFor(String timeZoneId, Instant now) {
		return currentFor(ZoneId.of(timeZoneId), now);
	}

	private BookingWindow currentFor(ZoneId timeZone, Instant now) {
		LocalDate localToday = now.atZone(timeZone).toLocalDate();
		return BookingWindow.startingOn(localToday);
	}

	/**
	 * 숙박이 현지 예약 기간 안인 시간대
	 * 그중 체크인 날짜가 현지 오늘인 시간대는 같은 시점으로 계산한 체크인 마감 기준별로 묶음
	 */
	public StayTimeZones eligibleTimeZonesForStay(LocalDate checkInDate, LocalDate checkOutDate) {
		Instant now = clock.instant();
		Set<String> timeZoneIds = new HashSet<>();
		Map<CheckInCutoff, Set<String>> checkInTodayByCutoff = new HashMap<>();
		for (ZoneId timeZone : AVAILABLE_TIME_ZONES) {
			if (!currentFor(timeZone, now).containsStay(checkInDate, checkOutDate)) {
				continue;
			}
			timeZoneIds.add(timeZone.getId());
			if (now.atZone(timeZone).toLocalDate().equals(checkInDate)) {
				checkInTodayByCutoff.computeIfAbsent(CheckInCutoff.of(now, timeZone), cutoff -> new TreeSet<>())
					.add(timeZone.getId());
			}
		}
		return new StayTimeZones(timeZoneIds, checkInTodayByCutoff);
	}

	public ReservationIndexingWindow currentIndexingWindow() {
		LocalDate utcToday = clock.instant().atZone(ZoneOffset.UTC).toLocalDate();
		BookingWindow latestLocalBookingWindow = BookingWindow.startingOn(utcToday.plusDays(1));
		return new ReservationIndexingWindow(
			utcToday.minusDays(1),
			latestLocalBookingWindow.endExclusive());
	}
}
