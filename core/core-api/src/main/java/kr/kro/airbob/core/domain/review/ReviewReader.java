package kr.kro.airbob.core.domain.review;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.reservation.port.ReservationReviewReader;
import kr.kro.airbob.core.domain.review.repository.ReviewRepository;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 리뷰 조회 구현 컴포넌트. 다른 도메인은 ReviewRepository 대신 이 컴포넌트(또는 이 컴포넌트가 구현한 포트)로 읽는다. */
@Component
@RequiredArgsConstructor
public class ReviewReader implements ReservationReviewReader {

	private final ReviewRepository reviewRepository;

	@Override
	public boolean hasPublishedReview(Long accommodationId, Long memberId) {
		return reviewRepository.existsByAccommodationIdAndAuthorIdAndStatus(
			accommodationId, memberId, ReviewStatus.PUBLISHED);
	}

	/**
	 * 회원이 쓴 게시 리뷰
	 * 없거나 다른 회원의 리뷰, 삭제·숨김 리뷰면 REVIEW_NOT_FOUND
	 */
	public Review readPublishedByAuthor(Long reviewId, Long memberId) {
		return reviewRepository.findByIdAndAuthorId(reviewId, memberId)
			.filter(review -> review.getStatus() == ReviewStatus.PUBLISHED)
			.orElseThrow(() -> new CoreException(ErrorType.REVIEW_NOT_FOUND));
	}

	/**
	 * 회원이 쓴 게시 리뷰를 쓰기 잠금으로 조회, 거절 기준은 readPublishedByAuthor와 같음
	 * 커밋할 때까지 같은 잠금 아래에서 현재 상태·평점·이미지를 봄
	 */
	public Review readPublishedByAuthorForUpdate(Long reviewId, Long memberId) {
		return reviewRepository.findByIdAndAuthorIdForUpdate(reviewId, memberId)
			.filter(review -> review.getStatus() == ReviewStatus.PUBLISHED)
			.orElseThrow(() -> new CoreException(ErrorType.REVIEW_NOT_FOUND));
	}

	/** 숙소의 게시된 리뷰를 커서 다음부터 한 페이지 읽는다. 이미지는 채우지 않는다. */
	public Slice<ReviewItem> readPublishedPage(
		Long accommodationId, CursorRequest.ReviewCursorPageRequest cursorRequest, ReviewSortType sortType) {
		return reviewRepository.findByAccommodationIdAndStatusWithCursor(
			accommodationId, ReviewStatus.PUBLISHED, cursorRequest.lastId(), cursorRequest.lastCreatedAt(),
			cursorRequest.lastRating(), sortType, PageRequest.of(0, cursorRequest.size()));
	}
}
