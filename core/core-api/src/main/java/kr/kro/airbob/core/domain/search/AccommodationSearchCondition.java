package kr.kro.airbob.core.domain.search;

import java.time.LocalDate;

import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;

/**
 * 숙소 검색 조건
 * 값은 요청 그대로, 비어 있으면 null
 */
public record AccommodationSearchCondition(
	String destination,
	Integer minPrice,
	Integer maxPrice,
	LocalDate checkIn,
	LocalDate checkOut,
	Integer adultOccupancy,
	Integer childOccupancy,
	Integer infantOccupancy,
	Integer petOccupancy,
	MapArea mapArea) {

	/** 네 좌표가 모두 있을 때만 만드는 지도 영역 */
	public record MapArea(
		double topLeftLat,
		double topLeftLng,
		double bottomRightLat,
		double bottomRightLng) {
	}

	/**
	 * 생략한 성인 수를 1명으로 채운 조건
	 * 다른 인원은 생략하면 0명으로 보고 그대로 둠
	 */
	public AccommodationSearchCondition withDefaultOccupancy() {
		if (adultOccupancy != null) {
			return this;
		}
		return new AccommodationSearchCondition(
			destination, minPrice, maxPrice, checkIn, checkOut,
			1, childOccupancy, infantOccupancy, petOccupancy, mapArea);
	}

	/**
	 * 성인과 아동 합계
	 * 32비트 정수를 넘을 수 있어 double로 계산
	 */
	public double totalGuests() {
		return (adultOccupancy != null ? adultOccupancy.longValue() : 0L)
			+ (childOccupancy != null ? childOccupancy : 0);
	}

	public boolean hasPet() {
		return petOccupancy != null && petOccupancy > 0;
	}

	public boolean hasDateRange() {
		return checkIn != null && checkOut != null;
	}

	// 유니코드 공백만인 목적지도 생략과 같음(요청 검증의 공백 판정과 같음)
	public boolean hasDestination() {
		return destination != null && !NotBlankWhenPresent.Validator.isBlank(destination);
	}
}
