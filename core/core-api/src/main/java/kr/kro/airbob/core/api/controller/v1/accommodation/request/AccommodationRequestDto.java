package kr.kro.airbob.core.api.controller.v1.accommodation.request;

import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AmenityRequestDto.AmenityInfo;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AmenityRequestDto.DistinctNames;
import kr.kro.airbob.core.domain.accommodation.AccommodationPatch;
import kr.kro.airbob.core.domain.accommodation.AccommodationUpdate;
import kr.kro.airbob.core.support.validation.ListSizeFirst;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AccommodationRequestDto {

	private static final int AMENITY_INFOS_MAX_SIZE = 100;
	private static final long BASE_PRICE_MAX = 10_000_000L;

	@Builder
	public record Update(
		@Size(min = 1, max = 50) @NotBlankWhenPresent String name,

		@Size(min = 1, max = 5000) @NotBlankWhenPresent String description,

		@Positive @Max(BASE_PRICE_MAX) Long basePrice,

		@Pattern(regexp = "KRW", message = "현재 지원하는 통화는 KRW입니다.") String currency,

		@Valid AddressRequestDto.AddressInfo addressInfo,

		@Size(max = AMENITY_INFOS_MAX_SIZE, groups = ListSizeFirst.ListSize.class, message = "{max}개 이하여야 합니다.") @DistinctNames List<@NotNull @Valid AmenityInfo> amenityInfos,

		@Valid PolicyRequestDto.OccupancyPolicyInfo occupancyPolicyInfo,

		@Size(max = 50) String type,
		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime checkInTime,

		@JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm[:ss]") LocalTime checkOutTime) {
		public AccommodationPatch toPatch() {
			return new AccommodationPatch(name, description, basePrice, currency, type, checkInTime, checkOutTime);
		}

		public AccommodationUpdate toUpdate() {
			return new AccommodationUpdate(
				toPatch(),
				addressInfo == null ? null : addressInfo.toNewAddress(),
				amenityInfos == null ? null : amenityInfos.stream()
					.map(info -> info == null ? null : info.toNewAmenity())
					.toList(),
				occupancyPolicyInfo == null ? null : occupancyPolicyInfo.toNewOccupancyPolicy());
		}
	}
}
