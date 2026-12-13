package kr.kro.airbob.core.api.controller.v1.commoncode.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.commoncode.CommonCodePatch;
import kr.kro.airbob.core.domain.commoncode.NewCommonCode;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CommonCodeRequestDto {

	// 신규 코드 생성. code 는 그룹 내 고유
	public record Create(
		@NotBlank @Size(max = 50) @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_]*$", message = "영문자로 시작하고 영문자·숫자·밑줄(_)만 쓸 수 있습니다.") String code,
		@NotBlank @Size(max = 100) @Pattern(regexp = "(?sU).*\\S.*", message = "공백일 수 없습니다.") String name,
		@Size(max = 255) String description,
		Integer sortOrder,
		Boolean isActive) {
		public Create {
			if (code != null) {
				code = code.strip();
			}
		}

		public NewCommonCode toNewCommonCode() {
			return new NewCommonCode(code, name, description, sortOrder, isActive);
		}
	}

	// 표시 속성 부분 수정(PATCH)
	// null 필드는 변경 X
	public record Update(
		@Size(max = 100) @Pattern(regexp = "(?sU).*\\S.*", message = "공백일 수 없습니다.") String name,
		@Size(max = 255) String description,
		Integer sortOrder,
		Boolean isActive) {
		public CommonCodePatch toPatch() {
			return new CommonCodePatch(name, description, sortOrder, isActive);
		}
	}
}
