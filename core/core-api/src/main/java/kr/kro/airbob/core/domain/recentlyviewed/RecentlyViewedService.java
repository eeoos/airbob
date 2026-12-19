package kr.kro.airbob.core.domain.recentlyviewed;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.RecentlyViewedAccommodationProjection;
import kr.kro.airbob.core.domain.wishlist.WishlistReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
@RequiredArgsConstructor
public class RecentlyViewedService {

	private final RecentlyViewedReader recentlyViewedReader;
	private final RecentlyViewedWriter recentlyViewedWriter;
	private final AccommodationReader accommodationReader;
	private final WishlistReader wishlistReader;
	private final PlatformTransactionManager transactionManager;

	// 게시 숙소만 기록, 없거나 게시되지 않은 숙소(0 이하 ID 포함)는 기록 없이 404(A001)
	public void addRecentlyViewed(Long accommodationId, Long memberId) {
		if (!accommodationReader.existsPublished(accommodationId)) {
			throw new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND);
		}
		recentlyViewedWriter.add(accommodationId, memberId);
	}

	public void removeRecentlyViewed(Long accommodationId, Long memberId) {
		recentlyViewedWriter.remove(accommodationId, memberId);
	}

	/**
	 * 최근 본 순서의 게시 숙소 목록
	 * 초안·게시 중단 숙소의 기록은 숨김만, 다시 게시하면 원래 viewed_at 자리에 다시 보임
	 * 삭제·없는 숙소의 기록은 다시 보일 수 없어 이때 지움
	 * Redis는 DB 연결 없이 읽고 지움, 숙소·찜은 그 사이 한 읽기 전용 트랜잭션에서 읽음
	 */
	public List<RecentlyViewedAccommodation> getRecentlyViewed(Long memberId) {
		List<RecentlyViewedEntry> entries = recentlyViewedReader.readRecent(memberId);
		if (entries.isEmpty()) {
			return List.of();
		}

		List<Long> recordedIds = entries.stream().map(RecentlyViewedEntry::accommodationId).toList();
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		transaction.setReadOnly(true);
		StoredAccommodations stored = transaction.execute(status -> readStoredAccommodations(memberId, recordedIds));

		List<Long> forgottenIds = recordedIds.stream().filter(id -> !stored.remainingIds().contains(id)).toList();
		if (!forgottenIds.isEmpty()) {
			log.info("Removing recently viewed history of deleted or missing accommodations: {}", forgottenIds);
			recentlyViewedWriter.removeAll(forgottenIds, memberId);
		}

		return entries.stream()
			.filter(entry -> stored.publishedById().containsKey(entry.accommodationId()))
			.map(entry -> new RecentlyViewedAccommodation(entry.viewedAt(),
				stored.publishedById().get(entry.accommodationId()),
				stored.wishlistedIds().contains(entry.accommodationId())))
			.toList();
	}

	/** 기록한 숙소 중 삭제되지 않은 숙소, 그중 게시 숙소의 카드와 본인 찜 여부 */
	private StoredAccommodations readStoredAccommodations(Long memberId, List<Long> recordedIds) {
		List<RecentlyViewedAccommodationProjection> accommodations = accommodationReader
			.readWithAddressAndReviewSummaryByIdInAndStatusNot(recordedIds, AccommodationStatus.DELETED);
		Set<Long> remainingIds = accommodations.stream()
			.map(RecentlyViewedAccommodationProjection::accommodationId)
			.collect(Collectors.toSet());
		Map<Long, RecentlyViewedAccommodationProjection> publishedById = accommodations.stream()
			.filter(projection -> projection.status() == AccommodationStatus.PUBLISHED)
			.collect(
				Collectors.toMap(RecentlyViewedAccommodationProjection::accommodationId, projection -> projection));
		Set<Long> wishlistedIds = publishedById.isEmpty()
			? Set.of()
			: wishlistReader.readWishlistedAccommodationIds(memberId, new ArrayList<>(publishedById.keySet()));
		return new StoredAccommodations(remainingIds, publishedById, wishlistedIds);
	}

	/**
	 * 한 트랜잭션에서 읽은 숙소 상태
	 * remainingIds는 기록을 남길 숙소(삭제되지 않은 숙소), publishedById는 보일 숙소의 카드
	 */
	private record StoredAccommodations(
		Set<Long> remainingIds,
		Map<Long, RecentlyViewedAccommodationProjection> publishedById,
		Set<Long> wishlistedIds) {
	}
}
