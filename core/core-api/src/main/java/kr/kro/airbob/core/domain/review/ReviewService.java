package kr.kro.airbob.core.domain.review;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummaryWriter;
import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.reservation.ReservationReader;
import kr.kro.airbob.core.domain.search.messaging.AccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorPageInfoCreator;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ReviewService {

	private final ReviewReader reviewReader;
	private final ReviewWriter reviewWriter;
	private final ReviewImageReader reviewImageReader;
	private final MemberReader memberReader;
	private final ReservationReader reservationReader;
	private final AccommodationReader accommodationReader;
	private final AccommodationReviewSummaryWriter summaryWriter;

	private final CursorPageInfoCreator cursorPageInfoCreator;
	private final AccommodationSearchRefreshPublisher searchRefreshPublisher;
	private final AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	private final Clock clock;

	/** 리뷰를 쓰고 리뷰 ID를 돌려준다. */
	@Transactional
	public Long createReview(Long accommodationId, int rating, String content, Long memberId) {

		// 일관된 읽기 전에 이 작성자의 중복 확인과 저장을 직렬화
		Member author = lockActiveMember(memberId);
		Accommodation accommodation = accommodationReader.readReviewable(accommodationId);

		validateReviewCreation(accommodation, memberId);

		Review savedReview = reviewWriter.create(accommodation, author, rating, content);

		updateReviewSummaryOnCreate(accommodation, rating);
		searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		cacheInvalidationPublisher.publish(
			accommodationId, AccommodationDetailCacheInvalidationReason.REVIEW);

		return savedReview.getId();
	}

	/**
	 * 본문과 평점 중 보낸 값만 바꾸고 리뷰 ID 반환
	 * null이면 지금 값 유지, 평점이 지금과 같으면 집계와 이벤트도 그대로
	 */
	@Transactional
	public Long updateReviewContent(Long reviewId, String content, Integer rating, Long memberId) {
		Review review = lockReviewByIdAndAuthorId(reviewId, memberId);

		// 삭제·숨김 리뷰는 작성자에게도 없는 리뷰와 같은 404(V001)
		if (review.getStatus() != ReviewStatus.PUBLISHED) {
			throw new CoreException(ErrorType.REVIEW_NOT_FOUND);
		}

		if (content != null) {
			review.updateContent(content);
		}

		// 평점 수정 시 요약(rating_sum/average) 원자적 반영 + 색인 갱신 이벤트
		if (rating != null && !rating.equals(review.getRating())) {
			int oldRating = review.getRating();
			review.updateRating(rating);
			summaryWriter.applyRatingChange(review.getAccommodation().getId(), oldRating, rating);
			searchRefreshPublisher.requestRefresh(
				review.getAccommodation().getAccommodationUid());
			cacheInvalidationPublisher.publish(
				review.getAccommodation().getId(), AccommodationDetailCacheInvalidationReason.REVIEW);
		}

		return review.getId();
	}

	@Transactional
	public void deleteReview(Long reviewId, Long memberId) {
		Review review = lockReviewByIdAndAuthorId(reviewId, memberId);

		// 이미 삭제/숨김된 리뷰는 삭제 대상이 아니다.
		// 가드가 없으면 재요청 시 removeReview 가 중복 호출되어 요약 집계가 어긋남
		if (review.getStatus() != ReviewStatus.PUBLISHED) {
			throw new CoreException(ErrorType.REVIEW_NOT_FOUND);
		}

		review.deleteByUser();

		updateReviewSummaryOnDelete(review.getAccommodation().getId(), review.getRating());

		searchRefreshPublisher.requestRefresh(
			review.getAccommodation().getAccommodationUid());
		cacheInvalidationPublisher.publish(
			review.getAccommodation().getId(), AccommodationDetailCacheInvalidationReason.REVIEW);
	}

	@Transactional(readOnly = true)
	public ReviewPage getReviews(
		Long accommodationId,
		CursorRequest.ReviewCursorPageRequest cursorRequest,
		ReviewSortType sortType) {

		// 공개 상세와 같이 게시되지 않았거나 없는 숙소는 리뷰도 404(A001)
		accommodationReader.readPublished(accommodationId);
		Slice<ReviewItem> reviewSlice = reviewReader.readPublishedPage(accommodationId, cursorRequest, sortType);

		List<ReviewItem> reviews = reviewSlice.getContent();

		if (!reviews.isEmpty()) {
			List<Long> reviewIds = reviews.stream()
				.map(ReviewItem::id)
				.toList();

			Map<Long, List<StoredImage>> imagesByReviewId = reviewImageReader.readByReviewIds(reviewIds);

			reviews = reviews.stream()
				.map(review -> review.withImages(imagesByReviewId.getOrDefault(review.id(), List.of())))
				.toList();
		}

		CursorResponse.PageInfo pageInfo = cursorPageInfoCreator.createPageInfo(
			reviewSlice.getContent(),
			reviewSlice.hasNext(),
			ReviewItem::id,
			ReviewItem::reviewedAt,
			ReviewItem::rating);

		return new ReviewPage(reviews, pageInfo);
	}

	private void validateReviewCreation(Accommodation accommodation, Long memberId) {
		Long accommodationId = accommodation.getId();
		// 숙소 호스트는 자기 숙소에 예약이 있어도 리뷰를 쓸 수 없음
		if (accommodation.getMember().getId().equals(memberId)) {
			throw new CoreException(ErrorType.REVIEW_CREATION_DENIED);
		}
		// 예약한 사용자인지와 체크아웃까지 완료했는지 확인
		if (!reservationReader.existsPastCompletedReservationByGuest(
			accommodationId, memberId, clock.instant())) {
			throw new CoreException(ErrorType.REVIEW_CREATION_DENIED);
		}
		// 이미 리뷰를 작성했는지 확인
		if (reviewReader.hasPublishedReview(accommodationId, memberId)) {
			throw new CoreException(ErrorType.REVIEW_ALREADY_EXISTS);
		}
	}

	private Member lockActiveMember(Long memberId) {
		return memberReader.readActiveForUpdate(memberId);
	}

	private Review lockReviewByIdAndAuthorId(Long reviewId, Long memberId) {
		// 요약이 커밋될 때까지 유지되는 같은 잠금 아래에서 현재 상태·평점 읽기
		return reviewReader.readByAuthorForUpdate(reviewId, memberId);
	}

	private void updateReviewSummaryOnCreate(Accommodation accommodation, int rating) {
		// 원자적 upsert: 행이 없으면 INSERT, 있으면 증가. 동시성/첫 리뷰 PK 중복 모두 안전.
		summaryWriter.applyNewReview(accommodation.getId(), rating);
	}

	private void updateReviewSummaryOnDelete(Long accommodationId, int rating) {
		summaryWriter.removeReview(accommodationId, rating);
	}
}
