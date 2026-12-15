package kr.kro.airbob.core.api.controller.v1.member.request;

import org.hibernate.validator.constraints.URL;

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
		// 화면의 이미지 주소로 쓰여 https만(javascript:·data:·http: 거절), 허용 호스트 범위는 아직 정하지 않음
		@Size(max = 255)
		@URL(protocol = "https")
		private String thumbnailImageUrl;

		public NewMember toNewMember() {
			return new NewMember(email, password, nickname, thumbnailImageUrl);
		}
	}
}
