package kr.kro.airbob.core.api.controller.v1.review;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponse;
import kr.kro.airbob.core.api.controller.v1.review.request.ReviewRequest;
import kr.kro.airbob.core.api.controller.v1.review.response.ReviewResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.domain.review.ReviewImageService;
import kr.kro.airbob.core.domain.review.ReviewService;
import kr.kro.airbob.core.domain.review.ReviewSortType;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class ReviewController {

	private final ReviewService reviewService;
	private final ReviewImageService reviewImageService;

	@PostMapping("/v1/accommodations/{accommodationId}/reviews")
	public ResponseEntity<ApiResponse<ReviewResponse.Create>> createReview(
		@PathVariable
		Long accommodationId,
		@Valid
		@RequestBody
		ReviewRequest.Create request,
		@CurrentMemberId
		Long memberId) {
		Long reviewId = reviewService.createReview(accommodationId, request.rating(), request.content(), memberId);
		ReviewResponse.Create response = new ReviewResponse.Create(reviewId);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(response));
	}

	@PatchMapping("/v1/reviews/{reviewId}")
	public ResponseEntity<ApiResponse<ReviewResponse.Update>> updateReview(
		@PathVariable
		Long reviewId,
		@Valid
		@RequestBody
		ReviewRequest.Update request,
		@CurrentMemberId
		Long memberId) {
		ReviewResponse.Update response = new ReviewResponse.Update(
			reviewService.updateReviewContent(reviewId, request.content(), request.rating(), memberId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@DeleteMapping("/v1/reviews/{reviewId}")
	public ResponseEntity<ApiResponse<Void>> deleteReview(
		@PathVariable
		Long reviewId,
		@CurrentMemberId
		Long memberId) {
		reviewService.deleteReview(reviewId, memberId);
		return ResponseEntity.ok(ApiResponse.success());
	}

	@PostMapping(value = "/v1/reviews/{reviewId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ApiResponse<ImageResponse.ImageUploadResult>> uploadReviewImages(
		@PathVariable
		Long reviewId,
		@RequestParam("images")
		List<MultipartFile> images,
		@CurrentMemberId
		Long memberId) {
		List<StoredImage> uploaded = reviewImageService.uploadReviewImages(reviewId, images, memberId);
		ImageResponse.ImageUploadResult response = ImageResponse.ImageUploadResult.from(
			uploaded.stream().map(ImageResponse.ImageInfo::from).toList());
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(response));
	}

	@DeleteMapping("/v1/reviews/{reviewId}/images/{imageId}")
	public ResponseEntity<ApiResponse<Void>> deleteReviewImage(
		@PathVariable
		Long reviewId,
		@PathVariable
		Long imageId,
		@CurrentMemberId
		Long memberId) {
		reviewImageService.deleteReviewImage(reviewId, imageId, memberId);
		return ResponseEntity.ok(ApiResponse.success());
	}

	@GetMapping("/v1/accommodations/{accommodationId}/reviews")
	public ResponseEntity<ApiResponse<ReviewResponse.ReviewInfos>> getReviews(
		@PathVariable
		Long accommodationId,
		@RequestParam(defaultValue = "LATEST")
		ReviewSortType sortType,
		@CursorParam
		CursorRequest.ReviewCursorPageRequest cursorRequest) {
		ReviewResponse.ReviewInfos response = ReviewResponse.ReviewInfos.from(
			reviewService.getReviews(accommodationId, cursorRequest, sortType));
		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
