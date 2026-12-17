package kr.kro.airbob.core.domain.reservation.inventory;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.port.AccommodationAvailability;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationAvailabilityReader;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindow;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 시간대의 예약 가능 기간을 정하고, 그 기간의 재고 스냅샷에서 지금 예약할 수 없는 구간을 찾는 조회
 * 현지 체크인 시각이 지난 오늘 밤은 견적이 거절하므로 예약할 수 없는 구간에 포함
 * 기간·체크인 마감·HOLD 만료를 한 번 읽은 시각 하나로 판단
 */
@Component
@RequiredArgsConstructor
public class ReservationAvailabilityReader implements AccommodationAvailabilityReader {

	private final BookingWindowProvider bookingWindowProvider;
	private final ReservationInventoryManager inventoryManager;
	private final Clock clock;

	@Override
	public AccommodationAvailability readAvailability(Long accommodationId, String timeZoneId,
		LocalTime checkInTime) {
		Instant queriedAt = clock.instant();
		BookingWindow bookingWindow = bookingWindowProvider.currentFor(timeZoneId, queriedAt);
		List<AccommodationAvailability.DateRange> unavailableRanges = inventoryManager
			.findUnavailableRangesSnapshot(
				accommodationId,
				bookingWindow.startInclusive(),
				bookingWindow.endExclusive(),
				queriedAt)
			.stream()
			.map(range -> new AccommodationAvailability.DateRange(range.startInclusive(), range.endExclusive()))
			.toList();
		LocalDate today = bookingWindow.startInclusive();
		if (isCheckInClosed(today, checkInTime, ZoneId.of(timeZoneId), queriedAt)) {
			unavailableRanges = withClosedNight(today, unavailableRanges);
		}
		return new AccommodationAvailability(
			bookingWindow.startInclusive(), bookingWindow.endExclusive(), unavailableRanges);
	}

	/**
	 * 오늘 밤의 현지 체크인 시각이 지났는지 여부
	 * 시간대 전환으로 없는 현지 시각이면 견적이 그 밤을 400/R012로 거절하므로 마감
	 * 두 번 있는 현지 시각은 견적과 같이 앞선 오프셋 기준
	 */
	private static boolean isCheckInClosed(LocalDate today, LocalTime checkInTime, ZoneId timeZone,
		Instant queriedAt) {
		LocalDateTime checkIn = today.atTime(checkInTime);
		List<ZoneOffset> offsets = timeZone.getRules().getValidOffsets(checkIn);
		return offsets.isEmpty() || !queriedAt.isBefore(checkIn.toInstant(offsets.getFirst()));
	}

	/**
	 * 오늘 하루를 더한 예약 불가 구간
	 * 내일부터 시작하는 첫 구간은 오늘부터로 늘려 한 구간으로 합침
	 */
	private static List<AccommodationAvailability.DateRange> withClosedNight(LocalDate today,
		List<AccommodationAvailability.DateRange> unavailableRanges) {
		LocalDate tomorrow = today.plusDays(1);
		List<AccommodationAvailability.DateRange> ranges = new ArrayList<>(unavailableRanges);
		if (!ranges.isEmpty() && !ranges.getFirst().startInclusive().isAfter(tomorrow)) {
			ranges.set(0, new AccommodationAvailability.DateRange(today, ranges.getFirst().endExclusive()));
		} else {
			ranges.addFirst(new AccommodationAvailability.DateRange(today, tomorrow));
		}
		return List.copyOf(ranges);
	}
}
