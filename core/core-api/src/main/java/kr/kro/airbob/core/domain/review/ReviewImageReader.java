package kr.kro.airbob.core.domain.review;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.review.repository.ReviewImageRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 리뷰 이미지 조회 구현 컴포넌트. */
@Component
@RequiredArgsConstructor
public class ReviewImageReader {

	private final ReviewImageRepository reviewImageRepository;

	/**
	 * 회원이 쓴 리뷰의 이미지
	 * 없거나 다른 회원의 이미지면 IMAGE_NOT_FOUND
	 */
	public ReviewImage readByAuthor(Long imageId, Long memberId) {
		return reviewImageRepository.findByIdAndReviewAuthorId(imageId, memberId)
			.orElseThrow(() -> new CoreException(ErrorType.IMAGE_NOT_FOUND));
	}

	public int countByReviewId(Long reviewId) {
		return reviewImageRepository.countByReviewId(reviewId);
	}

	/**
	 * 리뷰 ID별 이미지, 리뷰마다 이미지 ID 순서
	 * 이미지가 없는 리뷰는 맵에 없음
	 */
	public Map<Long, List<StoredImage>> readByReviewIds(List<Long> reviewIds) {
		return reviewImageRepository.findByReviewIdInOrderByIdAsc(reviewIds).stream()
			.collect(Collectors.groupingBy(
				reviewImage -> reviewImage.getReview().getId(),
				Collectors.mapping(StoredImage::from, Collectors.toList())));
	}
}
