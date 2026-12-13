package kr.kro.airbob.core.api.controller.v1.wishlist.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistRequestDto {

	public record Create(
		@NotBlank @Size(max = 255) String name) {
	}

	public record Update(
		@NotBlank @Size(max = 255) String name) {
	}

}
