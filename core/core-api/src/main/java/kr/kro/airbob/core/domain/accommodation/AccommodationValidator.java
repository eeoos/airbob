package kr.kro.airbob.core.domain.accommodation;

import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.AccommodationLocationResolver.ResolvedLocation;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationReservationReader;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationImageRepository;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroups;
import kr.kro.airbob.core.domain.commoncode.CommonCodeReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 숙소 수정과 게시의 입력·상태 검증. */
@Component
@RequiredArgsConstructor
public class AccommodationValidator {

	private static final String ADDRESS_INCOMPLETE_REASON = "우편번호·국가·도시·도로명을 모두 입력해야 합니다.";
	private static final String LOCATION_UNRESOLVED_REASON = "주소로 위치와 시간대를 확인할 수 없어 주소를 다시 입력해야 합니다.";
	private static final String CHECK_OUT_AFTER_CHECK_IN_REASON = "체크인 시간보다 늦을 수 없습니다.";
	private static final String AMENITY_COUNT_OVERFLOW_REASON = "같은 편의시설 개수의 합이 " + Integer.MAX_VALUE
		+ " 이하여야 합니다.";

	private final CommonCodeReader commonCodeReader;
	private final AccommodationReservationReader reservationReader;
	private final AccommodationImageRepository accommodationImageRepository;
	private final Clock clock;

	/** 숙소 유형이 활성 ACCOMMODATION_TYPE 코드인지. null이면 검사하지 않는다(유지). */
	public void validateType(String type) {
		if (type == null) {
			return;
		}
		if (!commonCodeReader.isValidCode(
			CommonCodeGroups.ACCOMMODATION_TYPE, type.toUpperCase(Locale.ROOT))) {
			throw new CoreException(ErrorType.ACCOMMODATION_INVALID_TYPE);
		}
	}

	/**
	 * 바뀐 뒤의 체크아웃 시간이 체크인 시간보다 늦지 않은지
	 * 늦으면 400(C001)과 check_out_time 항목
	 */
	public void validateTurnoverTimes(Accommodation accommodation, AccommodationPatch patch) {
		if (patch.checkInTime() == null && patch.checkOutTime() == null) {
			return;
		}
		LocalTime checkInTime = patch.checkInTime() != null
			? patch.checkInTime() : accommodation.getCheckInTime();
		LocalTime checkOutTime = patch.checkOutTime() != null
			? patch.checkOutTime() : accommodation.getCheckOutTime();
		if (checkInTime != null && checkOutTime != null && checkOutTime.isAfter(checkInTime)) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE,
				List.of(new ErrorField("check_out_time", CHECK_OUT_AFTER_CHECK_IN_REASON)));
		}
	}

	/**
	 * 편의시설 코드별 개수
	 * 0개 항목은 빼고 코드를 대문자로 맞춰 개수를 합산, 목록이 null이면 null(유지)
	 * 합이 정수 범위를 넘으면 400(C001)과 amenity_infos 항목
	 * 알 수 없는 코드면 ACCOMMODATION_INVALID_AMENITY
	 */
	public Map<String, Integer> countAmenities(List<NewAmenity> amenities) {
		if (amenities == null) {
			return null;
		}

		Map<String, Integer> amenityCountMap = amenities.stream()
			.filter(info -> info.count() > 0)
			.map(info -> new AbstractMap.SimpleEntry<>(
				info.name() == null ? null : info.name().toUpperCase(Locale.ROOT), info.count()))
			.collect(Collectors.toMap(
				Map.Entry::getKey,
				Map.Entry::getValue,
				this::sumAmenityCounts));

		boolean hasInvalidCode = amenityCountMap.keySet().stream()
			.anyMatch(code -> !commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, code));
		if (hasInvalidCode) {
			throw new CoreException(ErrorType.ACCOMMODATION_INVALID_AMENITY);
		}

		return amenityCountMap;
	}

	/** 미래 재고 예약이 있는 숙소의 체크인·체크아웃 시간과 시간대는 바꿀 수 없다. */
	public void validateTemporalSettingsChange(
		Accommodation accommodation,
		AccommodationPatch patch,
		ResolvedLocation resolvedLocation) {
		LocalTime nextCheckInTime = patch.checkInTime() != null
			? patch.checkInTime() : accommodation.getCheckInTime();
		LocalTime nextCheckOutTime = patch.checkOutTime() != null
			? patch.checkOutTime() : accommodation.getCheckOutTime();
		String nextTimeZoneId = resolvedLocation != null
			? resolvedLocation.timeZone().getId() : accommodation.getTimeZoneId();
		boolean temporalSettingsChanged = !Objects.equals(
			accommodation.getCheckInTime(), nextCheckInTime)
			|| !Objects.equals(accommodation.getCheckOutTime(), nextCheckOutTime)
			|| !Objects.equals(accommodation.getTimeZoneId(), nextTimeZoneId);
		if (temporalSettingsChanged
			&& reservationReader.existsFutureInventoryReservation(
				accommodation.getId(), clock.instant())) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE);
		}
	}

	/**
	 * 게시에 필요한 항목(이름, 설명, 주소·좌표·시간대, 가격, 유형, 인원 정책, 체크인·체크아웃, 이미지 1개 이상)이 모두 있는지
	 * 빠진 항목은 모두 모아 400(A009), field는 수정 요청의 JSON 이름, 목록은 field 오름차순
	 * 주소에서 계산되는 좌표·시간대 문제는 address_info 한 항목
	 * 빠진 항목이 없을 때만 이미지 수를 보고 400(A006)
	 */
	public void validateForPublishing(Accommodation accommodation) {
		List<ErrorField> missing = new ArrayList<>();
		if (accommodation.getName() == null || accommodation.getName().isBlank()) {
			missing.add(ErrorField.ofMissing("name"));
		}
		if (accommodation.getDescription() == null || accommodation.getDescription().isBlank()) {
			missing.add(ErrorField.ofMissing("description"));
		}
		findAddressProblem(accommodation)
			.ifPresent(reason -> missing.add(new ErrorField("address_info", reason)));
		if (accommodation.getBasePrice() == null) {
			missing.add(ErrorField.ofMissing("base_price"));
		} else if (accommodation.getBasePrice() < 1) {
			missing.add(ErrorField.ofAtLeast("base_price", 1));
		}
		if (accommodation.getType() == null) {
			missing.add(ErrorField.ofMissing("type"));
		}
		OccupancyPolicy policy = accommodation.getOccupancyPolicy();
		if (policy == null || policy.getMaxOccupancy() == null
			|| policy.getInfantOccupancy() == null
			|| policy.getPetOccupancy() == null) {
			missing.add(ErrorField.ofMissing("occupancy_policy_info"));
		}
		if (accommodation.getCheckInTime() == null) {
			missing.add(ErrorField.ofMissing("check_in_time"));
		}
		if (accommodation.getCheckOutTime() == null) {
			missing.add(ErrorField.ofMissing("check_out_time"));
		} else if (accommodation.getCheckInTime() != null
			&& accommodation.getCheckOutTime().isAfter(accommodation.getCheckInTime())) {
			missing.add(new ErrorField("check_out_time", CHECK_OUT_AFTER_CHECK_IN_REASON));
		}
		if (!missing.isEmpty()) {
			missing.sort(Comparator.comparing(ErrorField::field));
			throw new CoreException(ErrorType.PUBLISHING_VALIDATION_FAILED, List.copyOf(missing));
		}

		long imageCount = accommodationImageRepository.countByAccommodationId(accommodation.getId());
		int minImageCount = 1;
		if (imageCount < minImageCount) {
			throw new CoreException(ErrorType.ACCOMMODATION_IMAGE_COUNT_TOO_LOW);
		}
	}

	// 주소 필수 부분이 빠졌는지, 있으면 주소에서 계산한 좌표·시간대(IANA 지역 식별자)가 있는지
	private static Optional<String> findAddressProblem(Accommodation accommodation) {
		Address address = accommodation.getAddress();
		if (address == null
			|| address.getCountry() == null
			|| address.getCity() == null
			|| address.getStreet() == null
			|| address.getPostalCode() == null) {
			return Optional.of(ADDRESS_INCOMPLETE_REASON);
		}
		String timeZoneId = accommodation.getTimeZoneId();
		if (address.getLatitude() == null
			|| address.getLongitude() == null
			|| timeZoneId == null
			|| !ZoneId.getAvailableZoneIds().contains(timeZoneId)) {
			return Optional.of(LOCATION_UNRESOLVED_REASON);
		}
		return Optional.empty();
	}

	private int sumAmenityCounts(int first, int second) {
		try {
			return Math.addExact(first, second);
		} catch (ArithmeticException exception) {
			throw new CoreException(ErrorType.INVALID_INPUT_VALUE,
				List.of(new ErrorField("amenity_infos", AMENITY_COUNT_OVERFLOW_REASON)));
		}
	}
}
