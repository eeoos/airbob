package kr.kro.airbob.core.api.controller.v1.auth.request;

import jakarta.validation.constraints.Email;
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
		// 가입과 같은 이메일 형식, 형식이 틀리면 회원을 찾기 전에 400(C001)
		@NotBlank
		@Email
		private String email;
		@NotBlank
		private String password;
	}
}
