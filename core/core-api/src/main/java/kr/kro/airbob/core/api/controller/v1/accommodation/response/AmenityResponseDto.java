package kr.kro.airbob.core.api.controller.v1.accommodation.response;

import kr.kro.airbob.core.domain.accommodation.AccommodationAmenity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AmenityResponseDto {

	@Builder
	public record AmenityInfo(
		String type,
		Integer count) {
		public static AmenityInfo from(AccommodationAmenity amenity) {
			return AmenityInfo.builder()
				.type(amenity.getAmenityCode())
				.count(amenity.getCount())
				.build();
		}

	}
}
