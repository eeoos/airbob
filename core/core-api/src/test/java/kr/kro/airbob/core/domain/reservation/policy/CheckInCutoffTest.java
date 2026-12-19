package kr.kro.airbob.core.domain.reservation.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import kr.kro.airbob.core.domain.reservation.Reservation;

@DisplayName("오늘 밤 체크인 마감 기준")
class CheckInCutoffTest {

	// 시간대 전환이 없는 곳, 새벽·자정·30분 단위로 바뀌는 곳
	private static final List<String> TIME_ZONES = List.of("Asia/Seoul", "America/New_York", "Europe/London",
		"America/Santiago", "America/Havana", "Australia/Lord_Howe");
	private static final List<Duration> SHIFTS = List.of(Duration.ofHours(-12), Duration.ofHours(-3),
		Duration.ofHours(-1), Duration.ofMinutes(-30), Duration.ofSeconds(-1), Duration.ZERO, Duration.ofMillis(500),
		Duration.ofSeconds(1), Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofHours(3), Duration.ofHours(12));

	static Stream<Arguments> instantsAroundTransitions() {
		List<Arguments> cases = new ArrayList<>();
		Instant end = Instant.parse("2028-01-01T00:00:00Z");
		for (String timeZoneId : TIME_ZONES) {
			ZoneRules rules = ZoneId.of(timeZoneId).getRules();
			for (ZoneOffsetTransition transition = rules
				.nextTransition(Instant.parse("2027-01-01T00:00:00Z")); transition != null
					&& transition.getInstant()
						.isBefore(end); transition = rules.nextTransition(transition.getInstant())) {
				for (Duration shift : SHIFTS) {
					cases.add(Arguments.of(timeZoneId, transition.getInstant().plus(shift)));
				}
			}
		}
		cases.add(Arguments.of("Asia/Seoul", Instant.parse("2027-01-10T03:00:00.500Z")));
		cases.add(Arguments.of("Asia/Seoul", Instant.parse("2027-01-10T14:59:59.999Z")));
		return cases.stream();
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("instantsAroundTransitions")
	@DisplayName("시간대 전환 앞뒤의 어느 시점에서도 초 단위 체크인 시각마다 예약 달력·견적의 체크인 시점 규칙과 같은 마감 판정을 낸다")
	void matchesTheReservationCheckInInstantRule(String timeZoneId, Instant now) {
		ZoneId timeZone = ZoneId.of(timeZoneId);
		LocalDate today = now.atZone(timeZone).toLocalDate();

		CheckInCutoff cutoff = CheckInCutoff.at(now, timeZone);

		assertThat(candidateCheckInTimes(today, timeZone, now)).allSatisfy(checkInTime -> assertThat(
			closedByCutoff(cutoff, checkInTime))
			.as("%s 체크인 %s", timeZoneId, checkInTime)
			.isEqualTo(closedByReservationRule(today, checkInTime, timeZone, now)));
	}

	@Test
	@DisplayName("뉴욕 서머타임 시작일 00:30에는 지금까지와 없는 시각 02:00~02:59:59를 마감으로 둔다")
	void closesTheSkippedHourLaterToday() {
		CheckInCutoff cutoff = CheckInCutoff.at(Instant.parse("2027-03-14T05:30:00Z"), ZoneId.of("America/New_York"));

		assertThat(cutoff).isEqualTo(new CheckInCutoff(LocalTime.of(0, 30),
			List.of(new CheckInCutoff.ClosedRange(LocalTime.of(2, 0), LocalTime.of(2, 59, 59)))));
	}

	@Test
	@DisplayName("런던 서머타임 종료일 두 번째 01:30에는 앞선 오프셋으로 읽는 겹친 시각이 모두 지나 01:59:59까지 마감이다")
	void closesTheWholeRepeatedHourDuringItsSecondOccurrence() {
		ZoneId london = ZoneId.of("Europe/London");

		assertThat(CheckInCutoff.at(Instant.parse("2027-10-31T00:30:00Z"), london).closedThrough())
			.isEqualTo(LocalTime.of(1, 30));
		assertThat(CheckInCutoff.at(Instant.parse("2027-10-31T01:30:00Z"), london).closedThrough())
			.isEqualTo(LocalTime.of(1, 59, 59));
	}

	// 검색 질의와 같은 판정: closedThrough 이하이거나 마감 구간 안
	private static boolean closedByCutoff(CheckInCutoff cutoff, LocalTime checkInTime) {
		return !checkInTime.isAfter(cutoff.closedThrough()) || cutoff.closedRanges().stream()
			.anyMatch(range -> !checkInTime.isBefore(range.from()) && !checkInTime.isAfter(range.through()));
	}

	// 예약 달력(ReservationAvailabilityReader)과 견적이 쓰는 규칙
	private static boolean closedByReservationRule(LocalDate today, LocalTime checkInTime, ZoneId timeZone,
		Instant now) {
		return Reservation.findStayInstant(today, checkInTime, timeZone)
			.map(checkInAt -> !now.isBefore(checkInAt))
			.orElse(true);
	}

	// 1분 간격과, 판정이 바뀔 수 있는 지금·전환 시각 앞뒤의 초
	private static Set<LocalTime> candidateCheckInTimes(LocalDate today, ZoneId timeZone, Instant now) {
		Set<LocalTime> times = new TreeSet<>();
		for (int minute = 0; minute < 24 * 60; minute++) {
			times.add(LocalTime.ofSecondOfDay(minute * 60L));
		}
		List<LocalTime> boundaries = new ArrayList<>(List.of(now.atZone(timeZone).toLocalTime()));
		ZoneRules rules = timeZone.getRules();
		for (ZoneOffsetTransition transition = rules.nextTransition(now.minus(Duration.ofDays(2))); transition != null
			&& transition.getInstant()
				.isBefore(now.plus(Duration.ofDays(2))); transition = rules.nextTransition(transition.getInstant())) {
			if (!transition.getDateTimeBefore().toLocalDate().isAfter(today.plusDays(1))) {
				boundaries.add(transition.getDateTimeBefore().toLocalTime());
				boundaries.add(transition.getDateTimeAfter().toLocalTime());
			}
		}
		for (LocalTime boundary : boundaries) {
			LocalTime second = boundary.withNano(0);
			for (int delta = -2; delta <= 2; delta++) {
				times.add(second.plusSeconds(delta));
			}
		}
		return times;
	}
}
