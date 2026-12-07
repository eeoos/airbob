package kr.kro.airbob.core.api.controller.v1.wishlist.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistRequestDto {

	public record Create(
		@NotBlank(message = "위시리스트 이름은 공백일 수 없습니다.") @Size(min = 1, max = 255, message = "위시리스트 이름은 1자 이상 255자 이하여야 합니다.") String name) {
	}

	public record Update(
		@NotBlank(message = "위시리스트 이름은 공백일 수 없습니다.") @Size(min = 1, max = 255, message = "위시리스트 이름은 1자 이상 255자 이하여야 합니다.") String name) {
	}

}
