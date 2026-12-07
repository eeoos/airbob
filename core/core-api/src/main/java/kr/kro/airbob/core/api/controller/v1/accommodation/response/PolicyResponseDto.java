package kr.kro.airbob.core.api.controller.v1.accommodation.response;

import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class PolicyResponseDto {

	@Builder
	public record PolicyInfo(
		Integer maxOccupancy,
		Integer infantOccupancy,
		Integer petOccupancy) {
		public static PolicyResponseDto.PolicyInfo from(OccupancyPolicy policy) {
			if (policy == null)
				return PolicyResponseDto.PolicyInfo.builder().build();
			return PolicyResponseDto.PolicyInfo.builder()
				.maxOccupancy(policy.getMaxOccupancy())
				.infantOccupancy(policy.getInfantOccupancy())
				.petOccupancy(policy.getPetOccupancy())
				.build();
		}
	}
}
