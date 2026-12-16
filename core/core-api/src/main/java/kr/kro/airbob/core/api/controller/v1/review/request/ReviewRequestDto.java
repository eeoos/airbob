package kr.kro.airbob.core.api.controller.v1.review.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ReviewRequestDto {

	public record Create(

		@NotNull @Positive @Min(1) @Max(5) Integer rating,

		@NotBlank @NotBlankWhenPresent @Size(min = 1, max = 1024) String content) {
	}

	public record Update(

		@NotBlankWhenPresent @Size(min = 1, max = 1024) String content,

		@Min(1) @Max(5) Integer rating) {
	}

}
