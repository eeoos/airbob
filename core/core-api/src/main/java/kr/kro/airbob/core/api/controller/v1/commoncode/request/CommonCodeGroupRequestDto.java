package kr.kro.airbob.core.api.controller.v1.commoncode.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroupPatch;
import kr.kro.airbob.core.domain.commoncode.NewCommonCodeGroup;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class CommonCodeGroupRequestDto {

	public record Create(
		@NotBlank @Size(max = 50) @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_]*$", message = "영문자로 시작하고 영문자·숫자·밑줄(_)만 쓸 수 있습니다.") String groupCode,
		@NotBlank @Size(max = 100) @Pattern(regexp = "(?sU).*\\S.*", message = "공백일 수 없습니다.") String groupName,
		@Size(max = 255) String description,
		Boolean isActive) {
		public Create {
			if (groupCode != null) {
				groupCode = groupCode.trim();
			}
		}

		public NewCommonCodeGroup toNewCommonCodeGroup() {
			return new NewCommonCodeGroup(groupCode, groupName, description, isActive);
		}
	}

	public record Update(
		@Size(max = 100) @Pattern(regexp = "(?sU).*\\S.*", message = "공백일 수 없습니다.") String groupName,
		@Size(max = 255) String description,
		Boolean isActive) {
		public CommonCodeGroupPatch toPatch() {
			return new CommonCodeGroupPatch(groupName, description, isActive);
		}
	}
}
