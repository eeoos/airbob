package kr.kro.airbob.core.api.controller.v1.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

public class AuthRequestDto {
	@Getter
	@Builder
	@AllArgsConstructor
	@NoArgsConstructor
	public static class Login {
		@NotBlank
		private String email;
		@NotBlank
		private String password;
	}
}
