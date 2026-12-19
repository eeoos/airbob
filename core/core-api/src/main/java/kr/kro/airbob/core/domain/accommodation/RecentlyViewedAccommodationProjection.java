package kr.kro.airbob.core.domain.accommodation;

import java.math.BigDecimal;

import com.querydsl.core.annotations.QueryProjection;

/** 최근 본 숙소 카드 한 장의 숙소·주소·리뷰 요약, status로 표시(게시)와 숨김(그 밖) 구분 */
public record RecentlyViewedAccommodationProjection(
	Long accommodationId,
	AccommodationStatus status,
	String name,
	String thumbnailUrl,
	String country,
	String state,
	String city,
	String district,
	Integer totalReviewCount,
	BigDecimal averageRating) {
	@QueryProjection
	public RecentlyViewedAccommodationProjection {
	}
}
