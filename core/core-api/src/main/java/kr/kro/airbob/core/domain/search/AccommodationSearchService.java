package kr.kro.airbob.core.domain.search;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.policy.StayTimeZones;
import kr.kro.airbob.core.domain.search.port.SearchWishlistReader;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccommodationSearchService {

	private final AccommodationDocumentReader documentReader;
	private final SearchWishlistReader wishlistReader;
	private final BookingWindowProvider bookingWindowProvider;

	public AccommodationSearchPage getSearchResults(
		AccommodationSearchCondition condition,
		int page,
		Long memberId) {
		AccommodationSearchCondition search = condition.withDefaultOccupancy();

		// 색인의 maxGuests는 32비트 정수라 이보다 큰 합계를 수용하는 숙소는 없음
		if (search.totalGuests() > Integer.MAX_VALUE) {
			return AccommodationSearchPage.empty(page);
		}

		if (search.mapArea() == null && !search.hasDestination()) {
			return AccommodationSearchPage.empty(page);
		}

		StayTimeZones eligibleTimeZones = eligibleTimeZones(search);
		if (search.hasDateRange() && eligibleTimeZones.timeZoneIds().isEmpty()) {
			return AccommodationSearchPage.empty(page);
		}

		AccommodationDocumentHits hits = documentReader.search(search, eligibleTimeZones, page);
		List<AccommodationDocument> docs = hits.documents();
		if (docs.isEmpty()) {
			return AccommodationSearchPage.of(List.of(), page, hits.total());
		}

		List<Long> ids = docs.stream().map(AccommodationDocument::accommodationId).toList();
		Set<Long> wishlistIds = getWishlist(ids, memberId);

		List<AccommodationSearchItem> items = docs.stream()
			.map(d -> new AccommodationSearchItem(d, wishlistIds.contains(d.accommodationId())))
			.toList();
		return AccommodationSearchPage.of(items, page, hits.total());
	}

	private StayTimeZones eligibleTimeZones(AccommodationSearchCondition condition) {
		if (!condition.hasDateRange()) {
			return StayTimeZones.NONE;
		}
		return bookingWindowProvider.eligibleTimeZonesForStay(condition.checkIn(), condition.checkOut());
	}

	private Set<Long> getWishlist(List<Long> ids, Long memberId) {
		if (memberId == null)
			return Set.of();
		return wishlistReader.readWishlistedAccommodationIds(memberId, ids);
	}
}
