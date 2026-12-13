package kr.kro.airbob.core.api.controller.v1.accommodation.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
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

		@NotNull @PositiveOrZero Integer count) {
		public NewAmenity toNewAmenity() {
			return new NewAmenity(name, count);
		}
	}
}
