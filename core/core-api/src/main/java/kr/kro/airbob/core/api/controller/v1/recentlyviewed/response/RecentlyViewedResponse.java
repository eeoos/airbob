package kr.kro.airbob.core.api.controller.v1.recentlyviewed.response;

import java.time.Instant;
import java.util.List;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponse;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AddressResponse;
import kr.kro.airbob.core.domain.accommodation.RecentlyViewedAccommodationProjection;
import kr.kro.airbob.core.domain.recentlyviewed.RecentlyViewedAccommodation;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.NoArgsConstructor;

/** 최근 본 숙소 응답. 스키마 이름은 accommodation 응답에 있던 때와 같게 유지한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class RecentlyViewedResponse {

	@Builder
	public record RecentlyViewedAccommodationInfos(
		List<RecentlyViewedAccommodationInfo> accommodations,
		int totalCount) {
		public static RecentlyViewedAccommodationInfos from(List<RecentlyViewedAccommodation> accommodations) {
			List<RecentlyViewedAccommodationInfo> accommodationInfos = accommodations.stream()
				.map(RecentlyViewedAccommodationInfo::from)
				.toList();
			return RecentlyViewedAccommodationInfos.builder()
				.accommodations(accommodationInfos)
				.totalCount(accommodationInfos.size())
				.build();
		}
	}

	@Builder
	public record RecentlyViewedAccommodationInfo(
		Instant viewedAt,
		Long accommodationId,
		String accommodationName,
		String thumbnailUrl,
		AddressResponse.AddressSummaryInfo addressSummary,
		AccommodationResponse.ReviewSummary reviewSummary,
		Boolean isInWishlist) {
		public RecentlyViewedAccommodationInfo {
			// 요약 행 유무와 관계없이 리뷰 없음은 다른 숙소 응답처럼 0건·0점으로 표현한다.
			if (reviewSummary == null || Integer.valueOf(0).equals(reviewSummary.totalCount())) {
				reviewSummary = AccommodationResponse.ReviewSummary.of(null, null);
			}
		}

		public static RecentlyViewedAccommodationInfo from(RecentlyViewedAccommodation recentlyViewed) {
			return from(recentlyViewed.viewedAt(), recentlyViewed.accommodation(), recentlyViewed.wishlisted());
		}

		public static RecentlyViewedAccommodationInfo from(Instant viewedAt,
			RecentlyViewedAccommodationProjection accommodation, boolean isInWishlist) {
			AccommodationResponse.ReviewSummary reviewSummary = AccommodationResponse.ReviewSummary.of(
				accommodation.totalReviewCount(), accommodation.averageRating());
			return RecentlyViewedAccommodationInfo.builder()
				.viewedAt(viewedAt)
				.accommodationId(accommodation.accommodationId())
				.accommodationName(accommodation.name())
				.thumbnailUrl(accommodation.thumbnailUrl())
				.addressSummary(new AddressResponse.AddressSummaryInfo(
					accommodation.country(), accommodation.state(), accommodation.city(), accommodation.district()))
				.reviewSummary(reviewSummary)
				.isInWishlist(isInWishlist)
				.build();
		}
	}
}
