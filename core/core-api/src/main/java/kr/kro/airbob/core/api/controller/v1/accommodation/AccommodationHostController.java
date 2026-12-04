package kr.kro.airbob.core.api.controller.v1.accommodation;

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
import kr.kro.airbob.core.api.controller.v1.accommodation.request.AccommodationRequest;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponse;
import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationImageService;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class AccommodationHostController {

	private final AccommodationCommandService accommodationCommandService;
	private final AccommodationImageService accommodationImageService;
	private final AccommodationQueryService accommodationQueryService;

	@PostMapping("/v1/accommodations")
	public ResponseEntity<ApiResponse<AccommodationResponse.Create>> registerAccommodation(
		@CurrentMemberId
		Long memberId) {
		AccommodationResponse.Create response = new AccommodationResponse.Create(
			accommodationCommandService.createAccommodation(memberId));
		return ResponseEntity.status(HttpStatus.CREATED)
			.body(ApiResponse.success(response));
	}

	@PatchMapping("/v1/accommodations/{accommodationId}")
	public ResponseEntity<ApiResponse<Void>> updateAccommodation(
		@PathVariable
		Long accommodationId,
		@RequestBody
		@Valid
		AccommodationRequest.Update request,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.updateAccommodation(accommodationId, request.toUpdate(), memberId);
		return ResponseEntity.ok(ApiResponse.success());
	}

	@PatchMapping("/v1/accommodations/{accommodationId}/publish")
	public ResponseEntity<ApiResponse<Void>> publishAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.publishAccommodation(accommodationId, memberId);

		return ResponseEntity.ok(ApiResponse.success());
	}

	@PatchMapping("/v1/accommodations/{accommodationId}/unpublish")
	public ResponseEntity<ApiResponse<Void>> unpublishAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.unpublishAccommodation(accommodationId, memberId);

		return ResponseEntity.ok(ApiResponse.success());
	}

	@DeleteMapping("/v1/accommodations/{accommodationId}")
	public ResponseEntity<ApiResponse<Void>> deleteAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.deleteAccommodation(accommodationId, memberId);
		return ResponseEntity.ok(ApiResponse.success());
	}

	@PostMapping(value = "/v1/accommodations/{accommodationId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ApiResponse<ImageResponse.ImageUploadResult>> uploadAccommodationImages(
		@PathVariable
		Long accommodationId,
		@RequestParam("images")
		List<MultipartFile> images,
		@CurrentMemberId
		Long memberId) {
		List<StoredImage> uploaded = accommodationImageService.uploadImages(accommodationId, images, memberId);
		ImageResponse.ImageUploadResult response = ImageResponse.ImageUploadResult.from(
			uploaded.stream().map(ImageResponse.ImageInfo::from).toList());

		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(response));
	}

	@DeleteMapping("/v1/accommodations/{accommodationId}/images/{imageId}")
	public ResponseEntity<ApiResponse<Void>> deleteAccommodationImage(
		@PathVariable
		Long accommodationId,
		@PathVariable
		Long imageId,
		@CurrentMemberId
		Long memberId) {
		accommodationImageService.deleteImage(accommodationId, imageId, memberId);

		return ResponseEntity.ok(ApiResponse.success());
	}

	@GetMapping("/v1/profile/host/accommodations")
	public ResponseEntity<ApiResponse<AccommodationResponse.HostAccommodationInfos>> getHostAccommodations(
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@RequestParam(required = false)
		AccommodationStatus status,
		@CurrentMemberId
		Long memberId) {
		AccommodationResponse.HostAccommodationInfos response = AccommodationResponse.HostAccommodationInfos.from(
			accommodationQueryService.getMyAccommodations(memberId, request, status));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@GetMapping("/v1/profile/host/accommodations/{accommodationId}")
	public ResponseEntity<ApiResponse<AccommodationResponse.HostDetail>> getHostAccommodationDetail(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long hostId) {
		AccommodationResponse.HostDetail response = AccommodationResponse.HostDetail.from(
			accommodationQueryService.getHostAccommodationDetail(accommodationId, hostId));

		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
