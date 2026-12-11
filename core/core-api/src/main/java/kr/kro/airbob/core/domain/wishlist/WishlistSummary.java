package kr.kro.airbob.core.domain.wishlist;

import java.time.LocalDateTime;

import com.querydsl.core.annotations.QueryProjection;

/**
 * 목록 조회의 회원 활성 위시리스트 한 건
 * accommodationCount는 게시된 숙소의 연결 수, thumbnailImageUrl은 게시되고 사진이 있는 숙소 중 가장 최근에 추가한 숙소의 사진
 * createdAt은 저장된 UTC 시각이며 커서 키
 * wishlistAccommodationId는 요청한 숙소가 게시 상태로 이 목록에 있을 때의 연결 ID, 숙소를 묻지 않았거나 없으면 null
 */
public record WishlistSummary(
	Long id,
	String name,
	LocalDateTime createdAt,
	Long accommodationCount,
	String thumbnailImageUrl,
	Long wishlistAccommodationId) {
	@QueryProjection
	public WishlistSummary {
	}

	public WishlistSummary withThumbnailImageUrl(String url) {
		return new WishlistSummary(id, name, createdAt, accommodationCount, url, wishlistAccommodationId);
	}
}
