package kr.kro.airbob.core.api.controller.v1.coupon.request;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.NewPromotionCoupon;
import kr.kro.airbob.core.domain.coupon.promotion.Promotion;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponService;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PromotionCouponRequestDto {

	// 필드 하나만 보고 판정하는 규칙은 여기서 400(C001), 이벤트 날짜를 뺀 생략·null은 이벤트 값을 쓰므로 통과
	// 이벤트 값과 합친 회차의 조건(기간 안의 날짜, 정률 100 이하, 발급 시작 01시 이후이고 종료보다 앞이며 미래)은 도메인이 400(CP013)
	// 길이는 UTF-16 코드 단위
	public record Create(
		@NotNull LocalDate eventDate,
		@NotBlankWhenPresent @Size(max = Coupon.TEXT_MAX_LENGTH) String name,
		DiscountType discountType,
		@Positive Integer discountValue,
		@Positive Integer maxDiscountAmount,
		@PositiveOrZero Integer minPaymentPrice,
		@Positive Integer totalQuantity,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime issueStartTime,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime issueEndTime,
		@Min(1) @Max(Promotion.MAX_USABLE_DAYS) Integer usableDays,
		Boolean isActive) {
		public NewPromotionCoupon toNewPromotionCoupon() {
			return new NewPromotionCoupon(eventDate, name, discountType, discountValue, maxDiscountAmount,
				minPaymentPrice, totalQuantity, issueStartTime, issueEndTime, usableDays, isActive);
		}
	}

	/** 회차를 조회하는 이벤트 날짜의 기간, 두 날 포함 */
	@ValidPeriod
	public record Period(
		LocalDate from,
		LocalDate to) {
	}

	/**
	 * 조회 기간의 짝 검사
	 * 위반마다 관련 쿼리 이름을 속성으로 보고해 error.data의 field가 쿼리 이름
	 * to만 있으면 빠진 from, 순서가 바뀌었거나 최대 기간을 넘으면 두 날짜
	 * 저장할 수 있는 마지막 날짜보다 늦은 from은 기본 기간을 더할 때 날짜 범위를 넘을 수 있어 거절
	 */
	@Documented
	@Constraint(validatedBy = ValidPeriod.Validator.class)
	@Target(ElementType.TYPE)
	@Retention(RetentionPolicy.RUNTIME)
	public @interface ValidPeriod{

		String message() default "to는 from과 함께 입력해야 하며, 기간은 from부터 두 날을 포함해 31일까지여야 합니다.";

		Class<?>[] groups() default {};

		Class<? extends Payload>[] payload() default {};

		class Validator implements ConstraintValidator<ValidPeriod, Period> {

			@Override
			public boolean isValid(Period period, ConstraintValidatorContext context) {
				List<String> rejected = findRejectedDates(period.from(), period.to());
				if (rejected.isEmpty()) {
					return true;
				}
				context.disableDefaultConstraintViolation();
				rejected.forEach(name -> context
					.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
					.addPropertyNode(name).addConstraintViolation());
				return false;
			}

			private static List<String> findRejectedDates(LocalDate from, LocalDate to) {
				if (from == null) {
					return to == null ? List.of() : List.of("from");
				}
				if (from.isAfter(CouponTime.MAX_DATABASE_DATE)) {
					return List.of("from");
				}
				if (to == null) {
					return List.of();
				}
				long days = ChronoUnit.DAYS.between(from, to) + 1;
				return days >= 1 && days <= PromotionCouponService.MAX_PERIOD_DAYS ? List.of() : List.of("from", "to");
			}
		}
	}
}
