package kr.kro.airbob.core.domain.wishlist;

import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class WishlistService {

	private final MemberReader memberReader;
	private final AccommodationReader accommodationReader;
	private final WishlistReader wishlistReader;
	private final WishlistWriter wishlistWriter;

	private final CursorPageInfoCreator cursorPageInfoCreator;

	@Transactional
	public Long createWishlist(String name, Long memberId) {
		Member member = memberReader.readActive(memberId);
		return wishlistWriter.create(member, name).getId();
	}

	@Transactional
	public Long updateWishlist(Long wishlistId, String name, Long memberId) {
		Wishlist wishlist = wishlistReader.readOwnedForUpdate(wishlistId, memberId);
		wishlist.updateName(name);
		return wishlist.getId();
	}

	@Transactional
	public void deleteWishlist(Long wishlistId, Long memberId) {
		Wishlist wishlist = wishlistReader.readOwnedForUpdate(wishlistId, memberId);
		wishlistWriter.delete(wishlist);
	}

	@Transactional(readOnly = true)
	public WishlistSummaryPage getWishlists(CursorRequest.CursorPageRequest page, Long memberId,
		Long accommodationId) {
		Slice<WishlistSummary> slice = wishlistReader.readSummaries(memberId, accommodationId, page);
		CursorResponse.PageInfo pageInfo = cursorPageInfoCreator.createPageInfo(
			slice.getContent(), slice.hasNext(), WishlistSummary::id, WishlistSummary::createdAt);
		return new WishlistSummaryPage(slice.getContent(), pageInfo);
	}

	/**
	 * READ_COMMITTED, 일반 조회마다 새 스냅샷이라 목록 잠금을 기다린 뒤의 숙소 게시 여부·중복 확인이 그사이 커밋을 봄
	 * REPEATABLE_READ면 잠금 전 소유 확인이 만든 스냅샷을 잠금 뒤에도 써서 그사이 게시 중단된 숙소를 추가
	 * 그렇다고 중복 확인을 FOR SHARE로 하면 없는 키의 갭 잠금 때문에 서로 다른 새 목록의 첫 추가가 교착
	 * 같은 목록의 추가는 목록 잠금으로 줄을 서고, (목록, 숙소) 유일 제약이 마지막 방어
	 */
	@Transactional(isolation = Isolation.READ_COMMITTED)
	public Long createWishlistAccommodation(Long wishlistId, Long accommodationId, Long memberId) {
		Wishlist wishlist = wishlistReader.readOwnedForUpdate(wishlistId, memberId);
		Accommodation accommodation = accommodationReader.readPublished(accommodationId);
		return wishlistWriter.addAccommodation(wishlist, accommodation).getId();
	}

	@Transactional
	public Long updateWishlistAccommodation(Long wishlistAccommodationId, String memo, Long memberId) {
		WishlistAccommodation wishlistAccommodation = wishlistReader
			.readOwnedAccommodationForUpdate(wishlistAccommodationId, memberId);
		wishlistAccommodation.updateMemo(memo);
		return wishlistAccommodation.getId();
	}

	@Transactional
	public void deleteWishlistAccommodation(Long wishlistAccommodationId, Long memberId) {
		WishlistAccommodation wishlistAccommodation = wishlistReader
			.readOwnedAccommodationForUpdate(wishlistAccommodationId, memberId);
		wishlistWriter.removeAccommodation(wishlistAccommodation);
	}

	@Transactional(readOnly = true)
	public WishlistMembership getMembership(Long memberId, Long accommodationId, Long wishlistId) {
		return wishlistReader.readMembership(memberId, accommodationId, wishlistId);
	}

	@Transactional(readOnly = true)
	public WishlistAccommodationPage getWishlistAccommodations(Long wishlistId,
		CursorRequest.CursorPageRequest page, Long memberId) {
		String wishlistName = wishlistReader.readOwnedName(wishlistId, memberId);
		Slice<WishlistAccommodationItem> slice = wishlistReader.readPublishedAccommodations(wishlistId, page);
		CursorResponse.PageInfo pageInfo = cursorPageInfoCreator.createPageInfo(
			slice.getContent(),
			slice.hasNext(),
			WishlistAccommodationItem::wishlistAccommodationId,
			WishlistAccommodationItem::createdAt);
		return new WishlistAccommodationPage(wishlistName, slice.getContent(), pageInfo);
	}
}
