package kr.kro.airbob.core.domain.review;

import java.time.LocalDateTime;
import java.util.List;

import com.querydsl.core.annotations.QueryProjection;

import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.member.MemberDisplay;
import kr.kro.airbob.core.domain.member.MemberStatus;

/**
 * 숙소 리뷰 목록의 한 항목, 작성 시각은 UTC
 * 작성자 닉네임·이미지는 조회할 때의 회원 표시(탈퇴한 회원은 MemberDisplay 규칙)
 */
public record ReviewItem(
	long id,
	int rating,
	String content,
	LocalDateTime reviewedAt,
	String reviewerNickname,
	String reviewerThumbnailImageUrl,
	List<StoredImage> images) {

	@QueryProjection
	public ReviewItem(long id, int rating, String content, LocalDateTime reviewedAt,
		String reviewerNickname, String reviewerThumbnailImageUrl, MemberStatus reviewerStatus) {
		this(id, rating, content, reviewedAt,
			MemberDisplay.of(reviewerStatus, reviewerNickname, reviewerThumbnailImageUrl), List.of());
	}

	private ReviewItem(long id, int rating, String content, LocalDateTime reviewedAt, MemberDisplay reviewer,
		List<StoredImage> images) {
		this(id, rating, content, reviewedAt, reviewer.nickname(), reviewer.thumbnailImageUrl(), images);
	}

	public ReviewItem withImages(List<StoredImage> images) {
		return new ReviewItem(id, rating, content, reviewedAt, reviewerNickname, reviewerThumbnailImageUrl,
			images);
	}
}
