package kr.kro.airbob.core.api.controller.v1.accommodation.request;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.accommodation.NewAmenity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AmenityRequestDto {

	@Builder
	public record AmenityInfo(
		@NotBlank @Size(min = 1, max = 50) String name,

		@NotNull @Positive Integer count) {
		public NewAmenity toNewAmenity() {
			return new NewAmenity(name, count);
		}
	}

	/**
	 * 편의시설 목록에 같은 이름(대소문자 무시)이 두 번 있으면 뒤 항목마다 amenity_infos[i].name 위반
	 * null 항목과 빠진 이름은 다른 제약이 맡아 여기서는 건너뜀
	 */
	@Documented
	@Constraint(validatedBy = DistinctNames.Validator.class)
	@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
	@Retention(RetentionPolicy.RUNTIME)
	public @interface DistinctNames{
		String message() default "같은 편의시설을 두 번 보낼 수 없습니다.";

		Class<?>[] groups() default {};

		Class<? extends Payload>[] payload() default {};

		class Validator implements ConstraintValidator<DistinctNames, List<AmenityInfo>> {

			@Override
			public boolean isValid(List<AmenityInfo> amenities, ConstraintValidatorContext context) {
				if (amenities == null) {
					return true;
				}
				Set<String> names = new HashSet<>();
				boolean valid = true;
				for (int index = 0; index < amenities.size(); index++) {
					AmenityInfo amenity = amenities.get(index);
					if (amenity == null || amenity.name() == null
						|| names.add(amenity.name().toUpperCase(Locale.ROOT))) {
						continue;
					}
					if (valid) {
						context.disableDefaultConstraintViolation();
						valid = false;
					}
					context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
						.addPropertyNode("name").inIterable().atIndex(index)
						.addConstraintViolation();
				}
				return valid;
			}
		}
	}
}
