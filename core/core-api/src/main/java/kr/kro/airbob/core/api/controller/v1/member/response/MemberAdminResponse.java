package kr.kro.airbob.core.api.controller.v1.member.response;

import kr.kro.airbob.core.domain.member.MemberRole;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class MemberAdminResponse {

	public record RoleChanged(
		Long memberId,
		MemberRole role) {
	}
}
