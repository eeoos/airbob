package kr.kro.airbob.core.api.controller.v1.search.request;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.search.AccommodationSearchCondition;
import kr.kro.airbob.core.domain.search.AccommodationSearchPage;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AccommodationSearchRequestDto {
	public static final int DEFAULT_PAGE_SIZE = 18;
	public static final int MAX_PAGE_NUMBER = AccommodationSearchPage.MAX_PAGE_NUMBER;

	@Getter
	@Setter
	public static class Condition {

		// 낱말이 많은 긴 검색어는 Elasticsearch의 절 개수 한도를 넘어 503이 됨(200자부터 실패 확인)
		@Size(max = 100)
		private String destination;

		@Min(0)
		private Integer minPrice;
		@Min(0)
		private Integer maxPrice;

		private LocalDate checkIn;
		private LocalDate checkOut;

		@PositiveOrZero
		private Integer adultOccupancy;
		@PositiveOrZero
		private Integer childOccupancy;
		@PositiveOrZero
		private Integer infantOccupancy;
		@PositiveOrZero
		private Integer petOccupancy;

		private List<String> amenityTypes;

		private List<String> accommodationTypes;

		@AssertTrue(message = "체크인과 체크아웃 날짜는 함께 입력해야 하며, 체크아웃은 체크인보다 뒤여야 합니다.")
		public boolean isValidDateRange() {
			return (checkIn == null && checkOut == null)
				|| (checkIn != null && checkOut != null && checkOut.isAfter(checkIn));
		}

		@AssertTrue(message = "최대 가격은 최소 가격보다 크거나 같아야 합니다.")
		public boolean isValidPriceRange() {
			if (minPrice != null && maxPrice != null) {
				return minPrice <= maxPrice;
			}
			return true;
		}

		// 총 인원 수 계산 (유아, 펫 제외)
		public AccommodationSearchCondition toCondition(MapBounds mapBounds) {
			return new AccommodationSearchCondition(
				destination, minPrice, maxPrice, checkIn, checkOut,
				adultOccupancy, childOccupancy, infantOccupancy, petOccupancy,
				amenityTypes, accommodationTypes, mapBounds.toMapArea());
		}
	}

	@Getter
	@Setter
	public static class MapBounds {
		private Double topLeftLat;
		private Double topLeftLng;
		private Double bottomRightLat;
		private Double bottomRightLng;

		@AssertTrue(message = "지도 좌표는 4개를 함께 입력해야 하며, 위도 -90~90·경도 -180~180의 유한한 숫자이고 위쪽 위도가 아래쪽 이상이어야 합니다.")
		public boolean isValid() {
			if (topLeftLat == null && topLeftLng == null && bottomRightLat == null && bottomRightLng == null) {
				return true;
			}
			return hasAllBounds()
				&& validCoordinate(topLeftLat, 90) && validCoordinate(bottomRightLat, 90)
				&& validCoordinate(topLeftLng, 180) && validCoordinate(bottomRightLng, 180)
				&& topLeftLat >= bottomRightLat;
		}

		private boolean validCoordinate(double coordinate, double limit) {
			return Double.isFinite(coordinate) && coordinate >= -limit && coordinate <= limit;
		}

		public boolean hasAllBounds() {
			return topLeftLat != null && topLeftLng != null && bottomRightLat != null && bottomRightLng != null;
		}

		/** 네 좌표가 모두 있으면 지도 영역, 아니면 null. */
		public AccommodationSearchCondition.MapArea toMapArea() {
			if (!hasAllBounds()) {
				return null;
			}
			return new AccommodationSearchCondition.MapArea(topLeftLat, topLeftLng, bottomRightLat, bottomRightLng);
		}
	}
}
