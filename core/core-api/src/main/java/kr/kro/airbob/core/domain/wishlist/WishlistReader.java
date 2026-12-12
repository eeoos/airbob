package kr.kro.airbob.core.domain.wishlist;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationWishlistReader;
import kr.kro.airbob.core.domain.search.port.SearchWishlistReader;
import kr.kro.airbob.core.domain.wishlist.repository.WishlistAccommodationRepository;
import kr.kro.airbob.core.domain.wishlist.repository.WishlistRepository;
import kr.kro.airbob.core.domain.wishlist.repository.projection.WishlistAccommodationOwnerProjection;
import kr.kro.airbob.core.domain.wishlist.repository.projection.WishlistDetailHeaderProjection;
import kr.kro.airbob.core.domain.wishlist.repository.projection.WishlistThumbnailProjection;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 위시리스트 읽기 Implement 컴포넌트
 * accommodation과 search가 가진 포트도 구현해, 그 도메인들이 wishlist 도메인에 의존하지 않고 위시리스트 데이터를 읽음
 */
@Component
@RequiredArgsConstructor
public class WishlistReader implements AccommodationWishlistReader, SearchWishlistReader {

	private final WishlistRepository wishlistRepository;
	private final WishlistAccommodationRepository wishlistAccommodationRepository;

	/**
	 * 회원의 활성 위시리스트 잠금
	 * 잠그기 전에 잠금 없는 조회로 소유를 확인해 남의 목록 요청이 주인의 목록 행을 잠그지 않음
	 * 모든 변경이 부모 목록을 먼저 잠가 이름 변경, 목록 삭제, 숙소 연결 추가·삭제·메모 변경이 직렬화됨
	 */
	public Wishlist readOwnedForUpdate(Long wishlistId, Long memberId) {
		readOwnedHeader(wishlistId, memberId);
		return wishlistRepository.findByIdAndStatusForUpdate(wishlistId, WishlistStatus.ACTIVE)
			.orElseThrow(() -> new CoreException(ErrorType.WISHLIST_NOT_FOUND));
	}

	/**
	 * 부모 위시리스트, 저장된 숙소 순서로 잠금
	 * 없거나 지운 연결(삭제된 목록의 연결 포함)과 다른 회원의 연결 모두 404(W003)
	 * 앞선 소유 조회가 만든 RR 스냅샷 대신 잠금 대기 뒤의 현재 목록·연결을 다시 확인
	 */
	public WishlistAccommodation readOwnedAccommodationForUpdate(Long wishlistAccommodationId, Long memberId) {
		WishlistAccommodationOwnerProjection owner = wishlistAccommodationRepository
			.findOwnerById(wishlistAccommodationId)
			.orElseThrow(() -> new CoreException(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND));
		if (!memberId.equals(owner.memberId())) {
			throw new CoreException(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND);
		}
		wishlistRepository.findByIdAndStatusForUpdate(owner.wishlistId(), WishlistStatus.ACTIVE)
			.orElseThrow(() -> new CoreException(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND));
		return wishlistAccommodationRepository.findByIdForUpdate(wishlistAccommodationId)
			.orElseThrow(() -> new CoreException(ErrorType.WISHLIST_ACCOMMODATION_NOT_FOUND));
	}

	/** 잠금 없이 소유를 확인한 회원의 활성 위시리스트 이름 */
	public String readOwnedName(Long wishlistId, Long memberId) {
		return readOwnedHeader(wishlistId, memberId).name();
	}

	/** 없거나 지운 목록과 남의 목록 모두 404(W001) */
	private WishlistDetailHeaderProjection readOwnedHeader(Long wishlistId, Long memberId) {
		WishlistDetailHeaderProjection header = wishlistRepository
			.findDetailHeaderByIdAndStatus(wishlistId, WishlistStatus.ACTIVE)
			.orElseThrow(() -> new CoreException(ErrorType.WISHLIST_NOT_FOUND));
		if (!header.memberId().equals(memberId)) {
			throw new CoreException(ErrorType.WISHLIST_NOT_FOUND);
		}
		return header;
	}

	/**
	 * accommodationId는 선택
	 * 주면 요약마다 그 숙소의 저장 여부 포함
	 * 표지는 페이지의 목록 ID로 한 번 더 조회해 채움
	 */
	public Slice<WishlistSummary> readSummaries(Long memberId, Long accommodationId,
		CursorRequest.CursorPageRequest page) {
		Slice<WishlistSummary> summaries = wishlistRepository.findSummariesByMemberIdAndStatusWithCursor(
			memberId,
			WishlistStatus.ACTIVE,
			page.lastId(),
			page.lastCreatedAt(),
			accommodationId,
			PageRequest.of(0, page.size()));
		if (summaries.isEmpty()) {
			return summaries;
		}
		Map<Long, String> thumbnails = wishlistAccommodationRepository
			.findThumbnails(summaries.map(WishlistSummary::id).getContent()).stream()
			.filter(thumbnail -> thumbnail.getThumbnailUrl() != null)
			.collect(Collectors.toMap(WishlistThumbnailProjection::getWishlistId,
				WishlistThumbnailProjection::getThumbnailUrl));
		return summaries.map(summary -> summary.withThumbnailImageUrl(thumbnails.get(summary.id())));
	}

	public Slice<WishlistAccommodationItem> readPublishedAccommodations(Long wishlistId,
		CursorRequest.CursorPageRequest page) {
		return wishlistAccommodationRepository.findAccommodationsInWishlist(
			wishlistId, page.lastId(), page.lastCreatedAt(), PageRequest.of(0, page.size()));
	}

	public WishlistMembership readMembership(Long memberId, Long accommodationId, Long wishlistId) {
		var membership = wishlistAccommodationRepository.findMembership(memberId, accommodationId, wishlistId);
		boolean targetFound = membership.getTargetWishlist() != 0;
		return new WishlistMembership(membership.getAnyMembership() != 0,
			targetFound ? membership.getTargetMembership() != 0 : null, targetFound);
	}

	/** 회원의 활성 목록에 게시된 숙소로 저장돼 있는지(저장 여부 조회와 같은 기준) */
	@Override
	public boolean isInWishlist(Long accommodationId, Long viewerId) {
		return wishlistAccommodationRepository.existsByMemberAndAccommodation(
			viewerId, accommodationId, WishlistStatus.ACTIVE, AccommodationStatus.PUBLISHED);
	}

	@Override
	public Set<Long> readWishlistedAccommodationIds(Long memberId, List<Long> accommodationIds) {
		return wishlistAccommodationRepository.findAccommodationIdsByMemberIdAndAccommodationIds(
			memberId, accommodationIds);
	}
}
