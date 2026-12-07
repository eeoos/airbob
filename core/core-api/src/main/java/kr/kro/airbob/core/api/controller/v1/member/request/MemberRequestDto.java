package kr.kro.airbob.core.api.controller.v1.member.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.member.NewMember;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

public class MemberRequestDto {
	@Getter
	@Builder
	@AllArgsConstructor
	@NoArgsConstructor
	public static class Signup {
		@NotBlank
		@Size(min = 1, max = 20)
		private String nickname;
		@NotBlank
		@Email
		@Size(min = 1, max = 255)
		private String email;
		@NotBlank
		@Size(min = 8, max = 20)
		private String password;
		@Size(max = 255)
		private String thumbnailImageUrl;

		public NewMember toNewMember() {
			return new NewMember(email, password, nickname, thumbnailImageUrl);
		}
	}
}
