package kr.kro.airbob.core.api.controller.v1.member.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.member.NewMember;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import kr.kro.airbob.core.support.validation.StoredImageUrl;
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
		// 유니코드 공백(U+00A0 등)만 있는 값도 공백으로 봄, 앞뒤 공백은 받은 그대로 저장
		@NotBlank
		@NotBlankWhenPresent
		@Size(min = 1, max = 20)
		private String nickname;
		// 앞뒤의 유니코드 공백(U+00A0 등)도 거절
		@NotBlank
		@Email(regexp = NotBlankWhenPresent.NO_SURROUNDING_BLANK, flags = Pattern.Flag.DOTALL)
		@Size(min = 1, max = 255)
		private String email;
		@NotBlank
		@NotBlankWhenPresent
		@Size(min = 8, max = 20)
		private String password;
		// 화면의 이미지 주소로 쓰여 이 서비스의 이미지 저장소가 준 https 주소만
		@Size(max = 255)
		@StoredImageUrl
		private String thumbnailImageUrl;

		public NewMember toNewMember() {
			return new NewMember(email, password, nickname, thumbnailImageUrl);
		}
	}
}
