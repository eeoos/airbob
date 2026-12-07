package kr.kro.airbob.core.api.controller.v1.review.response;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponseDto;
import kr.kro.airbob.core.api.controller.v1.member.response.MemberResponseDto;
import kr.kro.airbob.core.domain.review.ReviewItem;
import kr.kro.airbob.core.domain.review.ReviewPage;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ReviewResponseDto {

	public record Create(
		long id) {
	}

	public record Update(
		long id) {
	}

	public record ReviewInfos(
		List<ReviewInfo> reviews,
		CursorResponse.PageInfo pageInfo

	) {
		public static ReviewInfos from(ReviewPage page) {
			return new ReviewInfos(
				page.reviews().stream().map(ReviewInfo::from).toList(),
				page.pageInfo());
		}
	}

	public record ReviewInfo(
		long id,
		int rating,
		String content,
		Instant reviewedAt,
		MemberResponseDto.MemberInfo reviewer,
		List<ImageResponseDto.ImageInfo> images) {

		public static ReviewInfo from(ReviewItem review) {
			return new ReviewInfo(
				review.id(),
				review.rating(),
				review.content(),
				review.reviewedAt() == null ? null : review.reviewedAt().toInstant(ZoneOffset.UTC),
				new MemberResponseDto.MemberInfo(
					review.reviewerId(), review.reviewerNickname(), review.reviewerThumbnailImageUrl()),
				review.images().stream().map(ImageResponseDto.ImageInfo::from).toList());
		}
	}
}
