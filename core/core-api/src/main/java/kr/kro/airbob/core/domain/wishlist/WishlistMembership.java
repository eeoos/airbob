package kr.kro.airbob.core.domain.wishlist;

/**
 * 회원의 활성 위시리스트 전체와 지정한 목록 하나에서의 숙소 저장 여부
 *
 * @param targetWishlistContains 지정한 목록이 회원의 활성 목록이 아니면 null
 */
public record WishlistMembership(
	boolean inAnyWishlist,
	Boolean targetWishlistContains,
	boolean targetWishlistFound) {
}
