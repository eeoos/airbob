package kr.kro.airbob.core.domain.wishlist.repository.projection;

/** 목록 ID와 그 목록의 표지 사진(native query 결과) */
public interface WishlistThumbnailProjection {

	Long getWishlistId();

	String getThumbnailUrl();
}
