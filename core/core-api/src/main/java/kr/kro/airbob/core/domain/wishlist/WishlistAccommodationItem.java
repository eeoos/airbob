package kr.kro.airbob.core.domain.wishlist;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.querydsl.core.annotations.QueryProjection;

/**
 * 위시리스트 상세의 게시된 숙소 한 건과 현재 카드 값
 * createdAt은 숙소를 추가한 UTC 시각이며 커서 키
 * averageRating·reviewCount는 후기 요약 행이 없으면 null
 */
public record WishlistAccommodationItem(
	long wishlistAccommodationId,
	String memo,
	long accommodationId,
	String accommodationName,
	String thumbnailUrl,
	String country,
	String state,
	String city,
	String district,
	BigDecimal averageRating,
	Integer reviewCount,
	LocalDateTime createdAt) {
	@QueryProjection
	public WishlistAccommodationItem {
	}
}
