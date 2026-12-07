package kr.kro.airbob.core.api.controller.v1.accommodation.request;

import java.time.LocalTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonFormat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AmenityRequestDto.AmenityInfo;
import kr.kro.airbob.core.domain.accommodation.AccommodationPatch;
import kr.kro.airbob.core.domain.accommodation.AccommodationUpdate;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AccommodationRequestDto {

	@Builder
	public record Update(
		@Size(min = 1, max = 50, message = "이름은 1~50자여야 합니다.") @NotBlankWhenPresent(message = "이름은 공백만으로 구성할 수 없습니다.") String name,

		@Size(min = 1, max = 5000, message = "설명은 1~5000자여야 합니다.") @NotBlankWhenPresent(message = "설명은 공백만으로 구성할 수 없습니다.") String description,

		@Positive(message = "기본 가격은 1 이상이어야 합니다.") Long basePrice,

		@Pattern(regexp = "KRW", message = "현재 지원하는 통화는 KRW입니다.") String currency,

		@Valid AddressRequestDto.AddressInfo addressInfo,

		List<@NotNull @Valid AmenityInfo> amenityInfos,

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
