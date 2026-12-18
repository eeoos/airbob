package kr.kro.airbob.core.api.controller.v1.member.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kr.kro.airbob.core.domain.member.MemberRole;
import kr.kro.airbob.core.support.validation.NotBlankWhenPresent;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class MemberAdminRequestDto {

	public record ChangeRole(
		@NotNull MemberRole role,
		@NotBlank @NotBlankWhenPresent @Size(min = 1, max = 255) String reason) {
		public ChangeRole {
			if (reason != null) {
				reason = reason.strip();
			}
		}
	}
}
