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
		@NotBlank(message = "편의시설 이름은 필수입니다.") @Size(min = 1, max = 50) String name,

		@NotNull(message = "편의시설 개수는 필수입니다.") @PositiveOrZero(message = "편의시설 개수는 0 이상이어야 합니다.") Integer count) {
		public NewAmenity toNewAmenity() {
			return new NewAmenity(name, count);
		}
	}
}
