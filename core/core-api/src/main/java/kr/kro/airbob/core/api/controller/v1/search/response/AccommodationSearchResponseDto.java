package kr.kro.airbob.core.api.controller.v1.search.response;

import java.math.BigDecimal;
import java.util.List;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AddressResponseDto;
import kr.kro.airbob.core.domain.search.AccommodationDocument;
import kr.kro.airbob.core.domain.search.AccommodationSearchPage;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AccommodationSearchResponseDto {

	@Builder
	public record AccommodationSearchInfo(
		long id,
		String name,
		String accommodationThumbnailUrl,
		String type,
		Long basePrice,
		String currency,
		AddressResponseDto.AddressSummaryInfo addressSummary,
		AddressResponseDto.Coordinate coordinate,
		AccommodationResponseDto.ReviewSummary reviewSummary,
		Boolean isInWishlist) {
		public static AccommodationSearchInfo from(AccommodationDocument doc, boolean isInWishlist) {

			AccommodationDocument.Location location = doc.location();
			return AccommodationSearchInfo.builder()
				.id(doc.accommodationId())
				.name(doc.name())
				.accommodationThumbnailUrl(doc.thumbnailUrl())
				.type(doc.type())
				.basePrice(doc.basePrice())
				.currency(doc.currency())
				.addressSummary(AddressResponseDto.AddressSummaryInfo.builder()
					.country(doc.country())
					.state(doc.state())
					.city(doc.city())
					.district(doc.district())
					.build())
				.coordinate(AddressResponseDto.Coordinate.builder()
					.latitude(location != null ? location.lat() : null)
					.longitude(location != null ? location.lon() : null)
					.build())
				.reviewSummary(AccommodationResponseDto.ReviewSummary.builder()
					.averageRating(doc.averageRating() != null
						? BigDecimal.valueOf(doc.averageRating())
						: BigDecimal.ZERO)
					.totalCount(doc.reviewCount() != null ? doc.reviewCount() : 0)
					.build())
				.isInWishlist(isInWishlist)
				.build();
		}
	}

	@Builder
	public record AccommodationSearchInfos(
		List<AccommodationSearchInfo> staySearchResultListing,
		PageInfo pageInfo) {
		public static AccommodationSearchInfos from(AccommodationSearchPage page) {
			return AccommodationSearchInfos.builder()
				.staySearchResultListing(page.items().stream()
					.map(item -> AccommodationSearchInfo.from(item.document(), item.wishlisted()))
					.toList())
				.pageInfo(PageInfo.from(page))
				.build();
		}
	}

	@Builder
	public record PageInfo(
		int pageSize,
		int currentPage,
		int totalPages,
		long totalElements,
		boolean isFirst,
		boolean isLast,
		boolean hasNext,
		boolean hasPrevious) {
		public static PageInfo from(AccommodationSearchPage page) {
			return PageInfo.builder()
				.pageSize(page.pageSize())
				.currentPage(page.currentPage())
				.totalPages(page.totalPages())
				.totalElements(page.totalElements())
				.isFirst(page.currentPage() == 0)
				.isLast(!page.hasNext())
				.hasNext(page.hasNext())
				.hasPrevious(page.currentPage() > 0)
				.build();
		}
	}
}
