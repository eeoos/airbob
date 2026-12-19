package kr.kro.airbob.core.domain.reservation.policy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;

/**
 * 숙소 현지 오늘 밤 체크인의 마감 기준(초 단위 현지 체크인 시각)
 * 예약 달력·견적과 같은 규칙(Reservation.findStayInstant): 체크인 시점이 지금과 같거나 지났으면 마감
 * 체크인 시각이 closedThrough 이하이거나 시간대 전환으로 없는 현지 시각(closedRanges)이면 마감
 * 두 번 있는 현지 시각은 앞선 오프셋으로 읽으므로, 지금이 두 번째 시각이면 겹친 시각 전체가 마감
 */
public record CheckInCutoff(
	LocalTime closedThrough,
	List<ClosedRange> closedRanges) {

	private static final LocalTime LAST_SECOND = LocalTime.of(23, 59, 59);

	public CheckInCutoff {
		closedRanges = List.copyOf(closedRanges);
	}

	/** 양 끝을 포함하는 초 단위 현지 시각 범위 */
	public record ClosedRange(
		LocalTime from,
		LocalTime through) {
	}

	/** 지금 이 시간대의 현지 오늘 밤 체크인 마감 기준 */
	public static CheckInCutoff of(Instant now, ZoneId timeZone) {
		ZonedDateTime localNow = now.atZone(timeZone);
		ZoneRules rules = timeZone.getRules();
		return new CheckInCutoff(findClosedThrough(localNow, rules), findClosedGaps(localNow.toLocalDate(), rules));
	}

	// 지금이 두 번 있는 현지 시각의 두 번째면 겹친 구간의 끝 직전까지, 아니면 지금 현지 시각(초 단위)까지
	private static LocalTime findClosedThrough(ZonedDateTime localNow, ZoneRules rules) {
		LocalDateTime local = localNow.toLocalDateTime();
		List<ZoneOffset> offsets = rules.getValidOffsets(local);
		if (offsets.size() > 1 && !localNow.getOffset().equals(offsets.getFirst())) {
			LocalDateTime overlapEnd = rules.getTransition(local).getDateTimeBefore();
			return overlapEnd.toLocalDate().isAfter(local.toLocalDate())
				? LAST_SECOND : overlapEnd.minusSeconds(1).toLocalTime();
		}
		return local.toLocalTime().truncatedTo(ChronoUnit.SECONDS);
	}

	// 오늘 안에 걸친, 시간대 전환으로 없는 현지 시각 구간
	private static List<ClosedRange> findClosedGaps(LocalDate today, ZoneRules rules) {
		LocalDateTime dayStart = today.atStartOfDay();
		LocalDateTime nextDayStart = today.plusDays(1).atStartOfDay();
		// 오프셋은 ±18시간 안이라 UTC로 읽은 앞뒤 이틀이면 오늘에 걸친 전환을 모두 지남
		Instant searchEnd = nextDayStart.plusDays(2).toInstant(ZoneOffset.UTC);
		List<ClosedRange> ranges = new ArrayList<>();
		for (ZoneOffsetTransition transition = rules
			.nextTransition(dayStart.minusDays(2).toInstant(ZoneOffset.UTC)); transition != null
				&& transition.getInstant()
					.isBefore(searchEnd); transition = rules.nextTransition(transition.getInstant())) {
			if (!transition.isGap()) {
				continue;
			}
			LocalDateTime from = pickLater(transition.getDateTimeBefore(), dayStart);
			LocalDateTime to = pickEarlier(transition.getDateTimeAfter(), nextDayStart);
			if (from.isBefore(to)) {
				ranges.add(new ClosedRange(from.toLocalTime(), to.minusSeconds(1).toLocalTime()));
			}
		}
		return ranges;
	}

	private static LocalDateTime pickLater(LocalDateTime first, LocalDateTime second) {
		return first.isAfter(second) ? first : second;
	}

	private static LocalDateTime pickEarlier(LocalDateTime first, LocalDateTime second) {
		return first.isBefore(second) ? first : second;
	}
}
