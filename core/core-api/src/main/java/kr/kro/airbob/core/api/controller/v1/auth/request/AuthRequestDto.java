package kr.kro.airbob.core.api.controller.v1.auth.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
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
		// 가입과 같은 이메일 형식(앞뒤의 유니코드 공백 불가), 형식이 틀리면 회원을 찾기 전에 400(C001)
		@NotBlank
		@Email(regexp = NotBlankWhenPresent.NO_SURROUNDING_BLANK, flags = Pattern.Flag.DOTALL)
		private String email;
		@NotBlank
		private String password;
	}
}
