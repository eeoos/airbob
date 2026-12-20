package kr.kro.airbob.core.domain.accommodation;

import java.math.BigDecimal;
import java.util.Optional;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.accommodation.repository.AccommodationReviewSummaryRepository;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 리뷰 요약 변경 구현 컴포넌트
 * 리뷰 도메인이 리뷰를 쓰거나 지우거나 평점을 바꿀 때 호출
 * 집계는 AccommodationReviewSummaryRepository의 원자적 SQL로 갱신
 */
@Component
@RequiredArgsConstructor
public class AccommodationReviewSummaryWriter {

	private final AccommodationReviewSummaryRepository summaryRepository;

	/**
	 * 행이 없으면 만들고 있으면 원자적으로 늘림
	 * 첫 리뷰를 동시에 써도 PK 중복 없이 합쳐짐
	 */
	public void applyNewReview(Long accommodationId, int rating) {
		summaryRepository.applyNewReview(accommodationId, rating);
	}

	/**
	 * 리뷰 수는 그대로 두고 평점 합계와 평균만 원자적으로 바꿈
	 * 평균(소수 둘째 자리)이 바뀌었으면 true, 합계만 바뀌고 평균이 그대로면 false
	 */
	public boolean applyRatingChange(Long accommodationId, int oldRating, int newRating) {
		Optional<BigDecimal> before = summaryRepository.findAverageRatingForUpdate(accommodationId);
		summaryRepository.applyRatingChange(accommodationId, oldRating, newRating);
		return !before.equals(summaryRepository.findAverageRating(accommodationId));
	}

	/** 원자적으로 줄이고 리뷰가 0건이 되면 요약 행 삭제 */
	public void removeReview(Long accommodationId, int rating) {
		summaryRepository.removeReview(accommodationId, rating);
		summaryRepository.deleteIfEmpty(accommodationId);
	}
}
