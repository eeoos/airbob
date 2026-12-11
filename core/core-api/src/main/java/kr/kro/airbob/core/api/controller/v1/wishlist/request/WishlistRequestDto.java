package kr.kro.airbob.core.api.controller.v1.wishlist.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistRequestDto {

	public record Create(
		@NotBlank(message = "위시리스트 이름을 입력해 주세요.") @Size(max = 255, message = "위시리스트 이름은 255자 이하여야 합니다.") String name) {
	}

	public record Update(
		@NotBlank(message = "위시리스트 이름을 입력해 주세요.") @Size(max = 255, message = "위시리스트 이름은 255자 이하여야 합니다.") String name) {
	}

}
