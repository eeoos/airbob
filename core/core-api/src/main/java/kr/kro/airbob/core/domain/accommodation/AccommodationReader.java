package kr.kro.airbob.core.domain.accommodation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/**
 * 다른 도메인이 AccommodationRepository 대신 숙소를 읽는 Implement 컴포넌트
 */
@Component
@RequiredArgsConstructor
public class AccommodationReader {

	private final AccommodationRepository accommodationRepository;

	public Accommodation readPublished(Long accommodationId) {
		return accommodationRepository.findByIdAndStatus(accommodationId, AccommodationStatus.PUBLISHED)
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));
	}

	/**
	 * 리뷰를 쓸 수 있는 숙소(게시·게시 중단, AccommodationStatus.REVIEWABLE_STATUSES)
	 * 초안·삭제·없는 숙소면 ACCOMMODATION_NOT_FOUND
	 */
	public Accommodation readReviewable(Long accommodationId) {
		return accommodationRepository.findByIdAndStatusIn(accommodationId, AccommodationStatus.REVIEWABLE_STATUSES)
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));
	}

	/**
	 * 호스트의 삭제되지 않은 숙소를 잠금 없이 읽기
	 * 없거나 다른 호스트의 숙소면 ACCOMMODATION_NOT_FOUND
	 */
	public Accommodation readOwned(Long accommodationId, Long hostId) {
		return accommodationRepository.findByIdAndMemberIdAndStatusNot(
			accommodationId, hostId, AccommodationStatus.DELETED)
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));
	}

	/**
	 * 호스트의 삭제되지 않은 숙소를 쓰기 잠금으로 읽기
	 * 없거나 다른 호스트의 숙소면 ACCOMMODATION_NOT_FOUND
	 */
	public Accommodation readOwnedForUpdate(Long accommodationId, Long hostId) {
		return accommodationRepository.findByIdAndMemberIdAndStatusNotForUpdate(
			accommodationId, hostId, AccommodationStatus.DELETED)
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));
	}

	/** 게시 숙소인지 잠금 없이 확인 */
	public boolean existsPublished(Long accommodationId) {
		return accommodationRepository.existsByIdAndStatus(accommodationId, AccommodationStatus.PUBLISHED);
	}

	/** 호스트의 삭제되지 않은 숙소인지 잠금 없이 확인 */
	public boolean existsOwned(Long accommodationId, Long hostId) {
		return accommodationRepository.existsByIdAndMemberIdAndStatusNot(
			accommodationId, hostId, AccommodationStatus.DELETED);
	}

	/**
	 * 게시 숙소의 시간대와 체크인 시간
	 * 게시 숙소가 아니면 ACCOMMODATION_NOT_FOUND
	 */
	public AccommodationBookingProjection readPublishedBookingProjection(Long accommodationId) {
		return accommodationRepository
			.findBookingProjectionByIdAndStatus(accommodationId, AccommodationStatus.PUBLISHED)
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));
	}

	/**
	 * 호스트 숙소 목록에서 커서 다음의 한 페이지
	 * status가 null이면 상태로 거르지 않음
	 */
	public Slice<HostAccommodationProjection> readHostPage(
		Long hostId, CursorRequest.CursorPageRequest cursorRequest, AccommodationStatus status) {
		return accommodationRepository.findMyAccommodationsByHostIdWithCursor(
			hostId,
			cursorRequest.lastId(),
			cursorRequest.lastCreatedAt(),
			status,
			PageRequest.of(0, cursorRequest.size()));
	}

	/**
	 * 호스트의 삭제되지 않은 숙소 상세
	 * 없거나 삭제됐거나 다른 호스트의 숙소면 ACCOMMODATION_NOT_FOUND
	 */
	public HostAccommodationDetailProjection readHostDetail(Long accommodationId, Long hostId) {
		return accommodationRepository.findWithDetailsByIdAndHostId(accommodationId, hostId)
			.orElseThrow(() -> new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND));
	}

	/** 예약 견적용 숙소와 숙박 인원 정책(잠그지 않음) */
	public Optional<Accommodation> findQuoteSnapshotByIdAndStatus(Long accommodationId, AccommodationStatus status) {
		return accommodationRepository.findQuoteSnapshotByIdAndStatus(accommodationId, status);
	}

	/**
	 * 체크아웃용 숙소와 숙박 인원 정책을 공유 잠금으로 바로(FOR SHARE NOWAIT) 읽기
	 * 잠금 실패를 포함한 Repository 예외는 바꾸지 않고 그대로 던짐
	 */
	public Optional<Accommodation> findBookingSnapshotForShare(Long accommodationId, AccommodationStatus status) {
		return accommodationRepository.findBookingSnapshotForShare(accommodationId, status);
	}

	/**
	 * 재고 seed 대상
	 * 상태가 같은 숙소를 ID 오름차순으로 커서 다음부터 읽기
	 */
	public List<InventorySeedTarget> readInventorySeedTargets(
		AccommodationStatus status, long afterAccommodationId, Pageable pageable) {
		return accommodationRepository.findInventorySeedTargets(status, afterAccommodationId, pageable);
	}

	/** 검색 문서용 숙소와 상세 연관 */
	public Optional<Accommodation> findWithDetailsByAccommodationUid(UUID accommodationUid) {
		return accommodationRepository.findWithDetailsByAccommodationUid(accommodationUid);
	}

	/**
	 * 최근 본 숙소 목록용 상태·주소·리뷰 요약
	 * 주어진 상태이거나 없는 숙소는 빠짐
	 */
	public List<RecentlyViewedAccommodationProjection> readWithAddressAndReviewSummaryByIdInAndStatusNot(
		List<Long> accommodationIds, AccommodationStatus status) {
		return accommodationRepository.findWithAddressAndReviewSummaryByIdInAndStatusNot(accommodationIds, status);
	}
}
