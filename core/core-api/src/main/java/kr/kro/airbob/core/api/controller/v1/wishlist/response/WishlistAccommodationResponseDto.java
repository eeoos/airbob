package kr.kro.airbob.core.api.controller.v1.wishlist.response;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AddressResponseDto;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationItem;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodationPage;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class WishlistAccommodationResponseDto {

	public record Create(
		long id) {
	}

	public record Update(
		long id) {
	}

	public record WishlistAccommodationInfos(
		List<WishlistAccommodationInfo> wishlistAccommodations,
		CursorResponse.PageInfo pageInfo,
		String wishlistName) {
		public static WishlistAccommodationInfos from(WishlistAccommodationPage page) {
			return new WishlistAccommodationInfos(
				page.accommodations().stream().map(WishlistAccommodationInfo::from).toList(),
				page.pageInfo(),
				page.wishlistName());
		}
	}

	public record WishlistAccommodationInfo(
		long wishlistAccommodationId,
		String memo,
		Instant createdAt,
		AccommodationResponseDto.AccommodationBasicInfo accommodation,
		AddressResponseDto.AddressSummaryInfo addressSummary,
		AccommodationResponseDto.ReviewSummary reviewSummary,
		Boolean isInWishlist) {
		public static WishlistAccommodationInfo from(WishlistAccommodationItem item) {
			return new WishlistAccommodationInfo(
				item.wishlistAccommodationId(),
				item.memo(),
				item.createdAt() == null ? null : item.createdAt().toInstant(ZoneOffset.UTC),
				new AccommodationResponseDto.AccommodationBasicInfo(
					item.accommodationId(), item.accommodationName(), item.thumbnailUrl()),
				new AddressResponseDto.AddressSummaryInfo(item.country(), item.state(), item.city(), item.district()),
				AccommodationResponseDto.ReviewSummary.of(item.reviewCount(), item.averageRating()),
				true // 위시리스트에 저장된 항목만 조회하므로 항상 true
			);
		}
	}
}
