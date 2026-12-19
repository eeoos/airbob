package kr.kro.airbob.core.api.controller.v1.search.request;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

@DisplayName("숙소 검색 요청 검증 테스트")
class AccommodationSearchRequestDtoValidationTest {

	private static final String MAP_BOUNDS_REASON = "지도 좌표는 4개를 함께 입력해야 하며, 위도 -90~90·경도 -180~180의 유한한 숫자이고 위쪽 위도가 아래쪽 이상이어야 합니다.";
	private static final String DATE_RANGE_REASON = "체크인과 체크아웃 날짜는 함께 입력해야 하며, 체크아웃은 체크인보다 뒤여야 합니다.";
	private static final String PRICE_RANGE_REASON = "최대 가격은 최소 가격보다 크거나 같아야 합니다.";

	private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

	@ParameterizedTest
	@MethodSource("invalidMapBounds")
	@DisplayName("지도 좌표는 빠졌거나 범위 밖·유한하지 않은 좌표마다, 두 위도가 유효하고 위쪽이 아래쪽보다 낮으면 경도 오류와 함께여도 두 위도에 같은 사유로 위반을 담는다")
	void rejectsPartialOutOfRangeNonFiniteAndInvertedMapBounds(Double top, Double left, Double bottom, Double right,
		List<String> fields) {
		assertThat(validator.validate(bounds(top, left, bottom, right)))
			.extracting(violation -> violation.getPropertyPath().toString(), violation -> violation.getMessage())
			.containsExactlyInAnyOrderElementsOf(
				fields.stream().map(field -> tuple(field, MAP_BOUNDS_REASON)).toList());
	}

	private static Stream<Arguments> invalidMapBounds() {
		return Stream.of(
			Arguments.of(38.0, null, null, null, List.of("topLeftLng", "bottomRightLat", "bottomRightLng")),
			Arguments.of(null, 126.0, 37.0, 128.0, List.of("topLeftLat")),
			Arguments.of(91.0, 126.0, 37.0, 128.0, List.of("topLeftLat")),
			Arguments.of(90.0001, 126.0, 37.0, 128.0, List.of("topLeftLat")),
			Arguments.of(38.0, -181.0, 37.0, 128.0, List.of("topLeftLng")),
			Arguments.of(38.0, 126.0, -91.0, 128.0, List.of("bottomRightLat")),
			Arguments.of(38.0, 126.0, 37.0, 181.0, List.of("bottomRightLng")),
			Arguments.of(Double.NaN, 126.0, 37.0, 128.0, List.of("topLeftLat")),
			Arguments.of(38.0, Double.POSITIVE_INFINITY, 37.0, 128.0, List.of("topLeftLng")),
			Arguments.of(38.0, 126.0, Double.NEGATIVE_INFINITY, 128.0, List.of("bottomRightLat")),
			Arguments.of(38.0, 126.0, 37.0, Double.NaN, List.of("bottomRightLng")),
			Arguments.of(91.0, null, 37.0, 181.0, List.of("topLeftLat", "topLeftLng", "bottomRightLng")),
			Arguments.of(36.0, 126.0, 37.0, 128.0, List.of("topLeftLat", "bottomRightLat")),
			Arguments.of(36.0, 126.0, 38.0, 190.0, List.of("topLeftLat", "bottomRightLat", "bottomRightLng")),
			Arguments.of(36.0, null, 38.0, 128.0, List.of("topLeftLat", "topLeftLng", "bottomRightLat")));
	}

	@Test
	@DisplayName("지도 좌표를 모두 생략하거나 세계 경계·날짜 변경선을 지나는 범위는 허용한다")
	void allowsOmittedBoundsWorldBoundaryAndDateLineCrossing() {
		assertThat(validator.validate(bounds(null, null, null, null))).isEmpty();
		assertThat(validator.validate(bounds(90.0, -180.0, -90.0, 180.0))).isEmpty();
		assertThat(validator.validate(bounds(10.0, 170.0, -10.0, -170.0))).isEmpty();
		assertThat(validator.validate(bounds(37.0, 126.0, 37.0, 126.0))).isEmpty();
	}

	private AccommodationSearchRequestDto.MapBounds bounds(Double top, Double left, Double bottom, Double right) {
		var bounds = new AccommodationSearchRequestDto.MapBounds();
		bounds.setTopLeftLat(top);
		bounds.setTopLeftLng(left);
		bounds.setBottomRightLat(bottom);
		bounds.setBottomRightLng(right);
		return bounds;
	}

	@Test
	@DisplayName("날짜의 과거 여부는 DTO가 아니라 숙소 현지 예약 창으로 검증한다")
	void allowsPastDatesForAccommodationLocalDateValidation() {
		AccommodationSearchRequestDto.Condition request = requestWithDates(
			LocalDate.of(2000, 1, 1),
			LocalDate.of(2000, 1, 2));

		assertThat(validator.validate(request)).isEmpty();
	}

	@ParameterizedTest
	@MethodSource("invalidDateRanges")
	@DisplayName("한쪽 날짜만 있으면 빠진 쪽, 체크아웃이 체크인보다 뒤가 아니면 두 날짜에 같은 사유로 위반을 담는다")
	void rejectsNonIncreasingDateRanges(LocalDate checkIn, LocalDate checkOut, List<String> fields) {
		AccommodationSearchRequestDto.Condition request = requestWithDates(checkIn, checkOut);

		assertThat(validator.validate(request))
			.extracting(violation -> violation.getPropertyPath().toString(), violation -> violation.getMessage())
			.containsExactlyInAnyOrderElementsOf(
				fields.stream().map(field -> tuple(field, DATE_RANGE_REASON)).toList());
	}

	private static Stream<Arguments> invalidDateRanges() {
		return Stream.of(
			Arguments.of(LocalDate.of(2026, 8, 12), LocalDate.of(2026, 8, 12), List.of("checkIn", "checkOut")),
			Arguments.of(LocalDate.of(2026, 8, 13), LocalDate.of(2026, 8, 12), List.of("checkIn", "checkOut")),
			Arguments.of(LocalDate.of(2026, 8, 13), null, List.of("checkOut")),
			Arguments.of(null, LocalDate.of(2026, 8, 14), List.of("checkIn")));
	}

	@Test
	@DisplayName("체크인과 체크아웃을 모두 생략하면 날짜 조건 없는 검색으로 허용한다")
	void allowsBothDatesToBeOmitted() {
		AccommodationSearchRequestDto.Condition request = requestWithDates(null, null);

		assertThat(validator.validate(request)).isEmpty();
	}

	@Test
	@DisplayName("최소 가격이 최대 가격보다 크면 두 가격에 같은 사유로 위반을 담고, 같거나 한쪽만 있으면 허용한다")
	void rejectsInvertedPriceRangeOnBothPrices() {
		AccommodationSearchRequestDto.Condition inverted = new AccommodationSearchRequestDto.Condition();
		inverted.setMinPrice(5);
		inverted.setMaxPrice(4);
		AccommodationSearchRequestDto.Condition equal = new AccommodationSearchRequestDto.Condition();
		equal.setMinPrice(5);
		equal.setMaxPrice(5);
		AccommodationSearchRequestDto.Condition minOnly = new AccommodationSearchRequestDto.Condition();
		minOnly.setMinPrice(5);

		assertThat(validator.validate(inverted))
			.extracting(violation -> violation.getPropertyPath().toString(), violation -> violation.getMessage())
			.containsExactlyInAnyOrder(tuple("minPrice", PRICE_RANGE_REASON), tuple("maxPrice", PRICE_RANGE_REASON));
		assertThat(validator.validate(equal)).isEmpty();
		assertThat(validator.validate(minOnly)).isEmpty();
	}

	private AccommodationSearchRequestDto.Condition requestWithDates(
		LocalDate checkIn,
		LocalDate checkOut) {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setCheckIn(checkIn);
		request.setCheckOut(checkOut);
		return request;
	}
}
