package kr.kro.airbob.core.domain.review;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationReviewSummaryWriter;
import kr.kro.airbob.core.domain.accommodation.cache.AccommodationDetailCacheInvalidationReason;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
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
	private final ReviewImageWriter reviewImageWriter;
	private final MemberReader memberReader;
	private final ReservationReader reservationReader;
	private final AccommodationReader accommodationReader;
	private final AccommodationReviewSummaryWriter summaryWriter;

	private final CursorPageInfoCreator cursorPageInfoCreator;
	private final AccommodationSearchRefreshPublisher searchRefreshPublisher;
	private final AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;
	private final S3ImageUploader s3ImageUploader;
	private final PlatformTransactionManager transactionManager;
	private final Clock clock;

	/** 리뷰를 쓰고 리뷰 ID 반환 */
	@Transactional
	public Long createReview(Long accommodationId, int rating, String content, Long memberId) {

		// 일관된 읽기 전에 이 작성자의 중복 확인과 저장을 직렬화
		Member author = memberReader.readActiveForUpdate(memberId);
		Accommodation accommodation = accommodationReader.readReviewable(accommodationId);

		validateReviewCreation(accommodation, memberId);

		Review savedReview = reviewWriter.create(accommodation, author, rating, content);

		summaryWriter.applyNewReview(accommodationId, rating);
		searchRefreshPublisher.requestRefresh(accommodation.getAccommodationUid());
		cacheInvalidationPublisher.publish(
			accommodationId, AccommodationDetailCacheInvalidationReason.REVIEW);

		return savedReview.getId();
	}

	/**
	 * 본문과 평점 중 보낸 값만 바꾸고 리뷰 ID 반환
	 * null이면 지금 값 유지, 평점이 지금과 같으면 집계와 이벤트도 그대로
	 * 평점이 바뀌어도 평균(소수 둘째 자리)이 그대로면 검색 문서와 상세가 같아 이벤트 없음
	 */
	@Transactional
	public Long updateReview(Long reviewId, String content, Integer rating, Long memberId) {
		Review review = reviewReader.readPublishedByAuthorForUpdate(reviewId, memberId);

		if (content != null) {
			review.updateContent(content);
		}

		// 평점 수정 시 요약(rating_sum/average) 원자적 반영, 평균이 바뀌면 색인 갱신·상세 캐시 무효화 이벤트
		if (rating != null && !rating.equals(review.getRating())) {
			int oldRating = review.getRating();
			review.updateRating(rating);
			boolean averageChanged = summaryWriter.applyRatingChange(review.getAccommodation().getId(), oldRating,
				rating);
			if (averageChanged) {
				searchRefreshPublisher.requestRefresh(
					review.getAccommodation().getAccommodationUid());
				cacheInvalidationPublisher.publish(
					review.getAccommodation().getId(), AccommodationDetailCacheInvalidationReason.REVIEW);
			}
		}

		return review.getId();
	}

	/**
	 * 리뷰를 삭제 상태로 바꾸고 집계에서 빼며, 리뷰의 이미지도 삭제
	 * 이미 삭제된 리뷰는 조회에서 거절되어 다시 요청해도 집계를 두 번 빼지 않음
	 * 이미지 파일은 삭제가 커밋된 뒤 트랜잭션 밖에서 한 번씩만 지움(실패는 기록만)
	 * 커밋이 실패하거나 결과를 모르면 파일을 남김
	 */
	public void deleteReview(Long reviewId, Long memberId) {
		List<String> imageUrls = new TransactionTemplate(transactionManager).execute(status -> {
			Review review = reviewReader.readPublishedByAuthorForUpdate(reviewId, memberId);

			review.deleteByUser();
			List<String> deletedImageUrls = reviewImageWriter.deleteAllByReviewId(reviewId);

			summaryWriter.removeReview(review.getAccommodation().getId(), review.getRating());

			searchRefreshPublisher.requestRefresh(
				review.getAccommodation().getAccommodationUid());
			cacheInvalidationPublisher.publish(
				review.getAccommodation().getId(), AccommodationDetailCacheInvalidationReason.REVIEW);
			return deletedImageUrls;
		});
		imageUrls.forEach(s3ImageUploader::delete);
	}

	@Transactional(readOnly = true)
	public ReviewPage getReviews(
		Long accommodationId,
		CursorRequest.ReviewCursorPageRequest cursorRequest,
		ReviewSortType sortType) {

		// 공개 상세와 같이 게시되지 않았거나 없는 숙소는 리뷰도 404(A001)
		if (!accommodationReader.existsPublished(accommodationId)) {
			throw new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND);
		}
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
}
