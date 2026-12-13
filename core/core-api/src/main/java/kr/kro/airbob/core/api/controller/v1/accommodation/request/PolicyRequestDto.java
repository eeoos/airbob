package kr.kro.airbob.core.api.controller.v1.accommodation.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import kr.kro.airbob.core.domain.accommodation.NewOccupancyPolicy;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PolicyRequestDto {

	@Builder
	public record OccupancyPolicyInfo(
		@NotNull @Positive Integer maxOccupancy,

		@NotNull @PositiveOrZero Integer infantOccupancy,

		@NotNull @PositiveOrZero Integer petOccupancy) {
		public NewOccupancyPolicy toNewOccupancyPolicy() {
			return new NewOccupancyPolicy(maxOccupancy, infantOccupancy, petOccupancy);
		}
	}
}
