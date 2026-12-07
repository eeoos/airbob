package kr.kro.airbob.core.api.controller.v1.accommodation.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.accommodation.NewAddress;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AddressRequestDto {

	@Builder
	public record AddressInfo(
		@NotBlank(message = "우편번호는 필수입니다.") @Size(min = 1, max = 12, message = "우편번호는 최대 12자입니다.") String postalCode,

		@NotBlank(message = "국가는 필수입니다.") @Size(min = 1, max = 255) String country,

		@Size(max = 255) String state,
		@NotBlank(message = "도시는 필수입니다.") @Size(min = 1, max = 255) String city,

		@Size(max = 255) String district,

		@NotBlank(message = "도로명 주소는 필수입니다.") @Size(min = 1, max = 255) String street,

		@Size(max = 255) String detail

	) {
		public NewAddress toNewAddress() {
			return new NewAddress(postalCode, country, state, city, district, street, detail);
		}
	}
}
