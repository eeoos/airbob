package kr.kro.airbob.core.api.controller.v1.wishlist.response;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import kr.kro.airbob.core.domain.wishlist.WishlistMembership;
import kr.kro.airbob.core.domain.wishlist.WishlistSummary;
import kr.kro.airbob.core.domain.wishlist.WishlistSummaryPage;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistResponseDto {

	public record Create(
		long id) {
	}

	public record Update(
		long id) {
	}

	public record Membership(
		boolean isInAnyWishlist,
		Boolean targetWishlistContains,
		boolean targetWishlistFound) {
		public static Membership from(WishlistMembership membership) {
			return new Membership(membership.inAnyWishlist(), membership.targetWishlistContains(),
				membership.targetWishlistFound());
		}
	}

	@Builder
	public record WishlistInfos(
		List<WishlistInfo> wishlists,
		CursorResponse.PageInfo pageInfo) {
		/** selection: 요청이 accommodationId를 지정했는지. 지정하지 않으면 isContained는 null이다. */
		public static WishlistInfos from(WishlistSummaryPage page, boolean selection) {
			return new WishlistInfos(
				page.wishlists().stream().map(summary -> WishlistInfo.from(summary, selection)).toList(),
				page.pageInfo());
		}
	}

	@Builder
	public record WishlistInfo(
		long id,
		String name,
		Instant createdAt,
		Long wishlistItemCount,
		String thumbnailImageUrl,
		Boolean isContained,
		Long wishlistAccommodationId) {
		public static WishlistInfo from(WishlistSummary summary, boolean selection) {
			return new WishlistInfo(
				summary.id(),
				summary.name(),
				summary.createdAt() == null ? null : summary.createdAt().toInstant(ZoneOffset.UTC),
				summary.accommodationCount().longValue(),
				summary.thumbnailImageUrl(),
				selection ? summary.wishlistAccommodationId() != null : null,
				summary.wishlistAccommodationId());
		}
	}
}
