package kr.kro.airbob.core.api.controller.v1.review;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.image.request.ImageRequestDto;
import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponseDto;
import kr.kro.airbob.core.api.controller.v1.review.request.ReviewRequestDto;
import kr.kro.airbob.core.api.controller.v1.review.response.ReviewResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.review.ReviewSortType;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import kr.kro.airbob.core.support.validation.ListSizeFirst;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class ReviewController {

	private final ReviewService reviewService;
	private final ReviewImageService reviewImageService;

	@PostMapping("/v1/accommodations/{accommodationId}/reviews")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<ReviewResponseDto.Create> createReview(
		@PathVariable
		Long accommodationId,
		@Valid
		@RequestBody
		ReviewRequestDto.Create request,
		@CurrentMemberId
		Long memberId) {
		Long reviewId = reviewService.createReview(accommodationId, request.rating(), request.content(), memberId);
		ReviewResponseDto.Create response = new ReviewResponseDto.Create(reviewId);
		return ApiResponse.success(response);
	}

	@PatchMapping("/v1/reviews/{reviewId}")
	public ApiResponse<ReviewResponseDto.Update> updateReview(
		@PathVariable
		Long reviewId,
		@Valid
		@RequestBody
		ReviewRequestDto.Update request,
		@CurrentMemberId
		Long memberId) {
		ReviewResponseDto.Update response = new ReviewResponseDto.Update(
			reviewService.updateReview(reviewId, request.content(), request.rating(), memberId));
		return ApiResponse.success(response);
	}

	@DeleteMapping("/v1/reviews/{reviewId}")
	public ApiResponse<Void> deleteReview(
		@PathVariable
		Long reviewId,
		@CurrentMemberId
		Long memberId) {
		reviewService.deleteReview(reviewId, memberId);
		return ApiResponse.success();
	}

	@PostMapping("/v1/reviews/{reviewId}/images/uploads")
	public ApiResponse<ImageResponseDto.IssueImageUploads> issueReviewImageUploads(
		@PathVariable
		Long reviewId,
		@Validated(ListSizeFirst.class)
		@RequestBody
		ImageRequestDto.IssueImageUploads request,
		@CurrentMemberId
		Long memberId) {
		return ApiResponse.success(ImageResponseDto.IssueImageUploads.from(
			reviewImageService.issueImageUploads(reviewId, request.toNewImageUploads(), memberId)));
	}

	@PostMapping("/v1/reviews/{reviewId}/images")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<ImageResponseDto.ImageUploadResult> confirmReviewImages(
		@PathVariable
		Long reviewId,
		@Validated(ListSizeFirst.class)
		@RequestBody
		ImageRequestDto.ConfirmImages request,
		@CurrentMemberId
		Long memberId) {
		List<StoredImage> attached = reviewImageService.confirmImages(reviewId, request.uploadIds(), memberId);
		ImageResponseDto.ImageUploadResult response = ImageResponseDto.ImageUploadResult.from(
			attached.stream().map(ImageResponseDto.ImageInfo::from).toList());
		return ApiResponse.success(response);
	}

	@DeleteMapping("/v1/reviews/{reviewId}/images/{imageId}")
	public ApiResponse<Void> deleteReviewImage(
		@PathVariable
		Long reviewId,
		@PathVariable
		Long imageId,
		@CurrentMemberId
		Long memberId) {
		reviewImageService.deleteReviewImage(reviewId, imageId, memberId);
		return ApiResponse.success();
	}

	@GetMapping("/v1/accommodations/{accommodationId}/reviews")
	public ApiResponse<ReviewResponseDto.ReviewInfos> getReviews(
		@PathVariable
		Long accommodationId,
		@RequestParam(defaultValue = "LATEST")
		ReviewSortType sortType,
		@CursorParam
		CursorRequest.ReviewCursorPageRequest cursorRequest) {
		ReviewResponseDto.ReviewInfos response = ReviewResponseDto.ReviewInfos.from(
			reviewService.getReviews(accommodationId, cursorRequest, sortType));
		return ApiResponse.success(response);
	}
}
