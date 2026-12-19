package kr.kro.airbob.core.api.controller.v1.search.request;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Max;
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

	@Getter
	@Setter
	@ValidStayAndPriceRanges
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

		@Min(1)
		private Integer adultOccupancy;
		@PositiveOrZero
		private Integer childOccupancy;
		@PositiveOrZero
		private Integer infantOccupancy;
		@PositiveOrZero
		private Integer petOccupancy;

		// 0부터 센 쪽 번호, 생략하면 0
		@Min(0)
		@Max(AccommodationSearchPage.MAX_PAGE_NUMBER)
		private Integer page;

		public AccommodationSearchCondition toCondition(MapBounds mapBounds) {
			return new AccommodationSearchCondition(
				destination, minPrice, maxPrice, checkIn, checkOut,
				adultOccupancy, childOccupancy, infantOccupancy, petOccupancy,
				mapBounds.toMapArea());
		}

		public int toPageNumber() {
			return page != null ? page : 0;
		}
	}

	@Getter
	@Setter
	@ValidMapBounds
	public static class MapBounds {
		private Double topLeftLat;
		private Double topLeftLng;
		private Double bottomRightLat;
		private Double bottomRightLng;

		public boolean hasAllBounds() {
			return topLeftLat != null && topLeftLng != null && bottomRightLat != null && bottomRightLng != null;
		}

		/** 네 좌표가 모두 있으면 지도 영역, 아니면 null */
		public AccommodationSearchCondition.MapArea toMapArea() {
			if (!hasAllBounds()) {
				return null;
			}
			return new AccommodationSearchCondition.MapArea(topLeftLat, topLeftLng, bottomRightLat, bottomRightLng);
		}
	}

	/**
	 * 체크인·체크아웃과 최소·최대 가격의 짝 검사
	 * 위반마다 관련 쿼리 이름을 속성으로 보고해 error.data의 field가 쿼리 이름
	 * 한쪽 날짜만 있으면 빠진 쪽, 체크아웃이 체크인보다 뒤가 아니면 두 날짜, 최소 가격이 최대 가격보다 크면 두 가격
	 */
	@Documented
	@Constraint(validatedBy = ValidStayAndPriceRanges.Validator.class)
	@Target(ElementType.TYPE)
	@Retention(RetentionPolicy.RUNTIME)
	public @interface ValidStayAndPriceRanges{

		String message() default "날짜나 가격 범위가 맞지 않습니다.";

		Class<?>[] groups() default {};

		Class<? extends Payload>[] payload() default {};

		class Validator implements ConstraintValidator<ValidStayAndPriceRanges, Condition> {

			private static final String DATE_RANGE_REASON = "체크인과 체크아웃 날짜는 함께 입력해야 하며, 체크아웃은 체크인보다 뒤여야 합니다.";
			private static final String PRICE_RANGE_REASON = "최대 가격은 최소 가격보다 크거나 같아야 합니다.";

			@Override
			public boolean isValid(Condition condition, ConstraintValidatorContext context) {
				List<String> dates = findRejectedDates(condition.getCheckIn(), condition.getCheckOut());
				Integer minPrice = condition.getMinPrice();
				Integer maxPrice = condition.getMaxPrice();
				List<String> prices = minPrice != null && maxPrice != null && minPrice > maxPrice
					? List.of("minPrice", "maxPrice") : List.of();
				if (dates.isEmpty() && prices.isEmpty()) {
					return true;
				}
				context.disableDefaultConstraintViolation();
				reportEach(context, DATE_RANGE_REASON, dates);
				reportEach(context, PRICE_RANGE_REASON, prices);
				return false;
			}

			private static List<String> findRejectedDates(LocalDate checkIn, LocalDate checkOut) {
				if (checkIn == null && checkOut == null) {
					return List.of();
				}
				if (checkIn == null) {
					return List.of("checkIn");
				}
				if (checkOut == null) {
					return List.of("checkOut");
				}
				return checkOut.isAfter(checkIn) ? List.of() : List.of("checkIn", "checkOut");
			}
		}
	}

	/**
	 * 지도 좌표 4개의 검사
	 * 모두 생략하면 통과, 하나라도 있으면 4개 모두 위도 -90~90·경도 -180~180의 유한한 숫자
	 * 빠졌거나 범위 밖·유한하지 않은 좌표마다, 두 위도가 유효하고 위쪽 위도가 아래쪽보다 낮으면 두 위도를 쿼리 이름으로 보고
	 */
	@Documented
	@Constraint(validatedBy = ValidMapBounds.Validator.class)
	@Target(ElementType.TYPE)
	@Retention(RetentionPolicy.RUNTIME)
	public @interface ValidMapBounds{

		String message() default "지도 좌표는 4개를 함께 입력해야 하며, 위도 -90~90·경도 -180~180의 유한한 숫자이고 위쪽 위도가 아래쪽 이상이어야 합니다.";

		Class<?>[] groups() default {};

		Class<? extends Payload>[] payload() default {};

		class Validator implements ConstraintValidator<ValidMapBounds, MapBounds> {

			@Override
			public boolean isValid(MapBounds bounds, ConstraintValidatorContext context) {
				if (bounds.getTopLeftLat() == null && bounds.getTopLeftLng() == null
					&& bounds.getBottomRightLat() == null && bounds.getBottomRightLng() == null) {
					return true;
				}
				List<String> rejected = new ArrayList<>();
				rejectInvalid(rejected, "topLeftLat", bounds.getTopLeftLat(), 90);
				rejectInvalid(rejected, "topLeftLng", bounds.getTopLeftLng(), 180);
				rejectInvalid(rejected, "bottomRightLat", bounds.getBottomRightLat(), 90);
				rejectInvalid(rejected, "bottomRightLng", bounds.getBottomRightLng(), 180);
				// 경도 오류와 상관없이 두 위도가 유효하면 순서도 검사
				if (!rejected.contains("topLeftLat") && !rejected.contains("bottomRightLat")
					&& bounds.getTopLeftLat() < bounds.getBottomRightLat()) {
					rejected.addAll(List.of("topLeftLat", "bottomRightLat"));
				}
				if (rejected.isEmpty()) {
					return true;
				}
				context.disableDefaultConstraintViolation();
				reportEach(context, context.getDefaultConstraintMessageTemplate(), rejected);
				return false;
			}

			private static void rejectInvalid(List<String> rejected, String queryName, Double coordinate,
				double limit) {
				if (coordinate == null || !Double.isFinite(coordinate) || coordinate < -limit || coordinate > limit) {
					rejected.add(queryName);
				}
			}
		}
	}

	// 쿼리 이름마다 같은 사유의 위반, Spring이 쿼리 이름의 필드 오류로 바꿈
	private static void reportEach(ConstraintValidatorContext context, String reason, List<String> queryNames) {
		queryNames.forEach(queryName -> context.buildConstraintViolationWithTemplate(reason)
			.addPropertyNode(queryName)
			.addConstraintViolation());
	}
}
