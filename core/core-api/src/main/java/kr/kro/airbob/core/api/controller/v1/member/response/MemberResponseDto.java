package kr.kro.airbob.core.api.controller.v1.member.response;

import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberProfile;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class MemberResponseDto {

	@Builder
	public record MemberInfo(
		long id,
		String nickname,
		String thumbnailImageUrl) {
		public static MemberInfo from(Member member) {
			if (member == null)
				return MemberInfo.builder().build();
			return MemberInfo.builder()
				.id(member.getId())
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
