package kr.kro.airbob.core.domain.wishlist;

import java.util.List;

import kr.kro.airbob.core.support.cursor.dto.CursorResponse;

/** 위시리스트의 게시된 숙소 한 페이지와 목록의 현재 이름 */
public record WishlistAccommodationPage(
	String wishlistName,
	List<WishlistAccommodationItem> accommodations,
	CursorResponse.PageInfo pageInfo) {
}
