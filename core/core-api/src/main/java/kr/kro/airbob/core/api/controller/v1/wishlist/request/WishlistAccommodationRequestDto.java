package kr.kro.airbob.core.api.controller.v1.wishlist.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistAccommodationRequestDto {

	public record Create(
		@Positive(message = "숙소 ID는 양수여야 합니다.") @NotNull(message = "숙소 ID는 필수입니다.") Long accommodationId) {
	}

	public record Update(
		@NotNull(message = "메모는 필수입니다.") @Size(max = 1024, message = "메모는 1,024자 이하여야 합니다.") String memo) {
	}
}
