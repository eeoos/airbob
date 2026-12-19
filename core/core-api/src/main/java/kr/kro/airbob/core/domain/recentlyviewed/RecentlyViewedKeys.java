package kr.kro.airbob.core.domain.recentlyviewed;

/**
 * 회원별 최근 본 숙소 기록을 담는 Redis ZSET의 키와 멤버
 * 점수는 기록 시각(epoch millis), 멤버는 19자리 0 채움 숙소 ID
 * 같은 점수 안에서 Redis가 멤버를 글자 순서로 놓아 0 채움으로 숫자 순서와 일치
 * 멤버가 숙소 ID 그대로이던 옛 키(recently_viewed:)는 형식이 섞이지 않도록 읽지 않음, 남은 만료(최대 7일)로 소멸
 */
final class RecentlyViewedKeys {

	private static final String PREFIX = "recently_viewed_v2:";
	private static final String MEMBER_FORMAT = "%019d";

	private RecentlyViewedKeys() {}

	static String of(Long memberId) {
		return PREFIX + memberId;
	}

	static String toMember(Long accommodationId) {
		return MEMBER_FORMAT.formatted(accommodationId);
	}
}
