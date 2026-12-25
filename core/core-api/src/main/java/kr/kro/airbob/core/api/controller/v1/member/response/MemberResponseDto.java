package kr.kro.airbob.core.api.controller.v1.member.response;

import kr.kro.airbob.core.domain.member.MemberProfile;
import kr.kro.airbob.core.domain.member.MemberRole;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class MemberResponseDto {

	/** 다른 회원에게 보이는 회원 정보, 회원 ID 없이 닉네임과 프로필 이미지만 */
	public record MemberInfo(
		String nickname,
		String thumbnailImageUrl) {
	}

	public record MeInfo(
		Long id,
		String email,
		String nickname,
		MemberRole role) {
		public static MeInfo from(MemberProfile profile) {
			return new MeInfo(profile.id(), profile.email(), profile.nickname(), profile.role());
		}
	}
}
