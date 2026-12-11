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

	public record WishlistInfos(
		List<WishlistInfo> wishlists,
		CursorResponse.PageInfo pageInfo) {
		/**
		 * accommodationIdRequested는 요청의 accommodationId 지정 여부
		 * 지정하지 않으면 isContained는 null
		 */
		public static WishlistInfos of(WishlistSummaryPage page, boolean accommodationIdRequested) {
			return new WishlistInfos(
				page.wishlists().stream().map(summary -> WishlistInfo.of(summary, accommodationIdRequested)).toList(),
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
		public static WishlistInfo of(WishlistSummary summary, boolean accommodationIdRequested) {
			return new WishlistInfo(
				summary.id(),
				summary.name(),
				summary.createdAt() == null ? null : summary.createdAt().toInstant(ZoneOffset.UTC),
				summary.accommodationCount(),
				summary.thumbnailImageUrl(),
				accommodationIdRequested ? summary.wishlistAccommodationId() != null : null,
				summary.wishlistAccommodationId());
		}
	}
}
