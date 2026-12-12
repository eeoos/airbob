package kr.kro.airbob.core.domain.accommodation;

import java.util.Set;

public enum AccommodationStatus {
	DRAFT,
	PUBLISHED,
	UNPUBLISHED,
	DELETED;

	/** 리뷰를 쓸 수 있는 숙소 상태, 게시 중단으로 체크아웃한 게스트의 작성 권리가 사라지지 않음 */
	private static final Set<AccommodationStatus> REVIEWABLE_STATUSES = Set.of(PUBLISHED, UNPUBLISHED);

	public boolean isReviewable() {
		return REVIEWABLE_STATUSES.contains(this);
	}

	public static Set<AccommodationStatus> reviewableStatuses() {
		return REVIEWABLE_STATUSES;
	}
}
