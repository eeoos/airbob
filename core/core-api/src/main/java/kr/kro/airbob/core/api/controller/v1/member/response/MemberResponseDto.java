package kr.kro.airbob.core.api.controller.v1.member.response;

import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberProfile;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class MemberResponseDto {

	/** 다른 회원에게 보이는 회원 정보, 회원 ID 없이 닉네임과 프로필 이미지만 */
	@Builder
	public record MemberInfo(
		String nickname,
		String thumbnailImageUrl) {
		public static MemberInfo from(Member member) {
			if (member == null)
				return MemberInfo.builder().build();
			return MemberInfo.builder()
				.nickname(member.getNickname())
				.thumbnailImageUrl(member.getThumbnailImageUrl())
				.build();
		}
	}

	public record MeInfo(
		Long id,
		String email,
		String nickname) {
		public static MeInfo from(MemberProfile profile) {
			return new MeInfo(profile.id(), profile.email(), profile.nickname());
		}
	}
}
