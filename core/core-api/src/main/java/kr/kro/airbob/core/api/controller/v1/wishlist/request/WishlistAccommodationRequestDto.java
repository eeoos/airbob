package kr.kro.airbob.core.api.controller.v1.wishlist.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistAccommodationRequestDto {

	public record Create(
		@Positive @NotNull Long accommodationId) {
	}

	public record Update(
		@NotNull @Size(max = 1024) String memo) {
	}
}
