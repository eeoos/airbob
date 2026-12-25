package kr.kro.airbob.core.api.controller.v1.coupon.request;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponQueryService;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyCouponRequestDto {

	/** 이벤트 캠페인을 조회하는 이벤트 날짜의 기간, 두 날 포함 */
	@Getter
	@Setter
	@ValidPeriod
	public static class Period {
		private LocalDate from;
		private LocalDate to;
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
				List<String> rejected = findRejectedDates(period.getFrom(), period.getTo());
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
				return days >= 1 && days <= DailyCouponQueryService.MAX_PERIOD_DAYS ? List.of() : List.of("from", "to");
			}
		}
	}
}
