package kr.kro.airbob.core.domain.accommodation;

import java.time.Clock;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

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

/** 숙소 수정·게시·삭제의 입력·상태 검증 */
@Component
@RequiredArgsConstructor
public class AccommodationValidator {

	private static final String ADDRESS_INCOMPLETE_REASON = "우편번호·국가·도시·도로명을 모두 입력해야 합니다.";
	private static final String LOCATION_UNRESOLVED_REASON = "주소로 위치와 시간대를 확인할 수 없어 주소를 다시 입력해야 합니다.";
	private static final String CHECK_OUT_AFTER_CHECK_IN_REASON = "체크인 시간보다 늦을 수 없습니다.";
	private static final String CHECK_IN_BEFORE_CHECK_OUT_REASON = "체크아웃 시간보다 이를 수 없습니다.";
	private static final String INVALID_AMENITY_REASON = "사용할 수 없는 편의시설입니다.";

	private final CommonCodeReader commonCodeReader;
	private final AccommodationReservationReader reservationReader;
	private final AccommodationImageRepository accommodationImageRepository;
	private final Clock clock;

	/**
	 * 숙소 유형이 활성 ACCOMMODATION_TYPE 코드인지 캐시로 검사(트랜잭션 밖의 첫 검사)
	 * null이면 검사하지 않음(유지)
	 */
	public void validateType(String type) {
		validateType(type, code -> commonCodeReader.isValidCode(CommonCodeGroups.ACCOMMODATION_TYPE, code));
	}

	/**
	 * 숙소 행을 잠근 뒤 저장 직전의 유형 재검사
	 * DB의 그룹·코드 행을 공유 잠금으로 읽어 이 트랜잭션이 끝날 때까지 비활성화를 막음
	 */
	public void validateTypeBeforeSave(String type) {
		validateType(type, code -> commonCodeReader.readActiveCodesForShare(
			CommonCodeGroups.ACCOMMODATION_TYPE, List.of(code)).contains(code));
	}

	private void validateType(String type, Predicate<String> isActive) {
		if (type != null && !isActive.test(type.toUpperCase(Locale.ROOT))) {
			throw new CoreException(ErrorType.ACCOMMODATION_INVALID_TYPE);
		}
	}

	/**
	 * 바뀐 뒤의 체크아웃 시간이 체크인 시간보다 늦지 않은지
	 * 늦으면 ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN, 같은 시간은 받음
	 * field는 체크아웃 시간을 보냈으면 check_out_time, 체크인 시간만 보냈으면 check_in_time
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
			ErrorField field = patch.checkOutTime() != null
				? new ErrorField("check_out_time", CHECK_OUT_AFTER_CHECK_IN_REASON)
				: new ErrorField("check_in_time", CHECK_IN_BEFORE_CHECK_OUT_REASON);
			throw new CoreException(ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN, List.of(field));
		}
	}

	/**
	 * 편의시설 코드(대문자로 맞춤)별 개수, 보낸 순서 유지, 코드는 캐시로 검사(트랜잭션 밖의 첫 검사)
	 * 목록이 null이면 null(유지)
	 * 활성 AMENITY_TYPE 코드가 아닌 항목이 있으면 ACCOMMODATION_INVALID_AMENITY와 그 항목 모두의 amenity_infos[i].name(field 오름차순)
	 * 같은 코드의 중복과 0개는 요청 검증이 먼저 거절
	 */
	public Map<String, Integer> normalizeAmenities(List<NewAmenity> amenities) {
		return normalizeAmenities(amenities,
			code -> commonCodeReader.isValidCode(CommonCodeGroups.AMENITY_TYPE, code));
	}

	/**
	 * 숙소 행을 잠근 뒤 저장 직전의 편의시설 재검사, 결과와 거절은 normalizeAmenities와 같음
	 * 보낸 코드의 DB 행을 한 번에 공유 잠금으로 읽어 이 트랜잭션이 끝날 때까지 비활성화를 막음
	 */
	public Map<String, Integer> normalizeAmenitiesBeforeSave(List<NewAmenity> amenities) {
		if (amenities == null) {
			return null;
		}
		Set<String> activeCodes = commonCodeReader.readActiveCodesForShare(CommonCodeGroups.AMENITY_TYPE,
			amenities.stream().map(amenity -> amenity.name().toUpperCase(Locale.ROOT)).toList());
		return normalizeAmenities(amenities, activeCodes::contains);
	}

	private Map<String, Integer> normalizeAmenities(List<NewAmenity> amenities, Predicate<String> isActive) {
		if (amenities == null) {
			return null;
		}

		Map<String, Integer> amenityCountMap = new LinkedHashMap<>();
		List<ErrorField> invalidAmenities = new ArrayList<>();
		for (int index = 0; index < amenities.size(); index++) {
			NewAmenity amenity = amenities.get(index);
			String code = amenity.name().toUpperCase(Locale.ROOT);
			if (!isActive.test(code)) {
				invalidAmenities.add(new ErrorField("amenity_infos[" + index + "].name", INVALID_AMENITY_REASON));
			} else if (amenityCountMap.putIfAbsent(code, amenity.count()) != null) {
				throw new IllegalStateException("Duplicate amenity codes must be rejected by request validation.");
			}
		}
		if (!invalidAmenities.isEmpty()) {
			invalidAmenities.sort(Comparator.comparing(ErrorField::field));
			throw new CoreException(ErrorType.ACCOMMODATION_INVALID_AMENITY, List.copyOf(invalidAmenities));
		}
		return amenityCountMap;
	}

	/**
	 * 체크인·체크아웃 시간, 시간대, 나라·주·도시 중 하나가 바뀌는데
	 * 체크아웃 시각이 지나지 않은 유효 예약이나 만료 전 HOLD가 있으면 ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION
	 * 나라·주·도시는 글자 그대로 비교, 비어 있던 값을 채워도 바뀐 것
	 * 새 위치가 없으면(null) 주소와 시간대는 그대로
	 */
	public void validateScheduleChange(
		Accommodation accommodation,
		AccommodationPatch patch,
		ResolvedLocation resolvedLocation) {
		boolean timesChanged = isChanged(accommodation.getCheckInTime(), patch.checkInTime())
			|| isChanged(accommodation.getCheckOutTime(), patch.checkOutTime());
		boolean locationChanged = resolvedLocation != null
			&& (!Objects.equals(accommodation.getTimeZoneId(), resolvedLocation.timeZone().getId())
				|| isRegionChanged(accommodation.getAddress(), resolvedLocation.address()));
		if ((timesChanged || locationChanged) && hasUpcomingReservation(accommodation)) {
			throw new CoreException(ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);
		}
	}

	/**
	 * 체크아웃 시각이 지나지 않은 유효 예약이나 만료 전 HOLD가 있으면 ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION
	 * 새 예약만 막으려면 게시 중단
	 */
	public void validateDeletable(Accommodation accommodation) {
		if (hasUpcomingReservation(accommodation)) {
			throw new CoreException(ErrorType.ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION);
		}
	}

	/**
	 * 게시에 필요한 항목(이름, 설명, 주소·좌표·시간대, 가격, 유형, 인원 정책, 체크인·체크아웃, 이미지 1개 이상)이 모두 있는지 검사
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

	// 주소 필수 부분이 빠졌는지, 있으면 주소에서 계산한 좌표·시간대(IANA 지역 식별자)가 있는지 확인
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

	private boolean hasUpcomingReservation(Accommodation accommodation) {
		return reservationReader.existsFutureInventoryReservationForShare(accommodation.getId(), clock.instant());
	}

	// 보낸 시간(null이면 유지)이 지금 시간과 다른지
	private static boolean isChanged(LocalTime current, LocalTime next) {
		return next != null && !next.equals(current);
	}

	private static boolean isRegionChanged(Address current, Address next) {
		return current == null
			|| !Objects.equals(current.getCountry(), next.getCountry())
			|| !Objects.equals(current.getState(), next.getState())
			|| !Objects.equals(current.getCity(), next.getCity());
	}
}
