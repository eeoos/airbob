package kr.kro.airbob.core.domain.wishlist;

import java.util.List;

import kr.kro.airbob.core.support.cursor.dto.CursorResponse;

/** 회원의 활성 위시리스트 한 페이지, 최신순 */
public record WishlistSummaryPage(
	List<WishlistSummary> wishlists,
	CursorResponse.PageInfo pageInfo) {
}
