package kr.kro.airbob.core.domain.member;

/**
 * 남에게 보이는 회원 표시(닉네임, 프로필 이미지)
 * 탈퇴한 회원은 닉네임 "탈퇴한 회원"과 이미지 null, 휴면 회원은 돌아올 사람이라 원래 표시
 * 리뷰 작성자와 공개 숙소 상세의 호스트 자리에 씀, 예약 상대방 자리는 맞을 사람을 알아야 해 원래 표시 그대로
 */
public record MemberDisplay(String nickname, String thumbnailImageUrl) {

	private static final String WITHDRAWN_NICKNAME = "탈퇴한 회원";

	public static MemberDisplay of(MemberStatus status, String nickname, String thumbnailImageUrl) {
		if (status == MemberStatus.DELETED) {
			return new MemberDisplay(WITHDRAWN_NICKNAME, null);
		}
		return new MemberDisplay(nickname, thumbnailImageUrl);
	}
}
