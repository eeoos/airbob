package kr.kro.airbob.core.api.controller.v1.accommodation;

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

import kr.kro.airbob.core.api.controller.v1.accommodation.request.AccommodationRequestDto;
import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.controller.v1.image.request.ImageRequestDto;
import kr.kro.airbob.core.api.controller.v1.image.response.ImageResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationImageService;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import kr.kro.airbob.core.support.validation.ListSizeFirst;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class AccommodationHostController {

	private final AccommodationCommandService accommodationCommandService;
	private final AccommodationImageService accommodationImageService;
	private final AccommodationQueryService accommodationQueryService;

	@PostMapping("/v1/accommodations")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<AccommodationResponseDto.Create> registerAccommodation(
		@CurrentMemberId
		Long memberId) {
		AccommodationResponseDto.Create response = new AccommodationResponseDto.Create(
			accommodationCommandService.createAccommodation(memberId));
		return ApiResponse.success(response);
	}

	@PatchMapping("/v1/accommodations/{accommodationId}")
	public ApiResponse<Void> updateAccommodation(
		@PathVariable
		Long accommodationId,
		@RequestBody
		@Validated(ListSizeFirst.class)
		AccommodationRequestDto.Update request,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.updateAccommodation(accommodationId, request.toUpdate(), memberId);
		return ApiResponse.success();
	}

	@PatchMapping("/v1/accommodations/{accommodationId}/publish")
	public ApiResponse<Void> publishAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.publishAccommodation(accommodationId, memberId);

		return ApiResponse.success();
	}

	@PatchMapping("/v1/accommodations/{accommodationId}/unpublish")
	public ApiResponse<Void> unpublishAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.unpublishAccommodation(accommodationId, memberId);

		return ApiResponse.success();
	}

	@DeleteMapping("/v1/accommodations/{accommodationId}")
	public ApiResponse<Void> deleteAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		accommodationCommandService.deleteAccommodation(accommodationId, memberId);
		return ApiResponse.success();
	}

	@PostMapping("/v1/accommodations/{accommodationId}/images/uploads")
	public ApiResponse<ImageResponseDto.IssueImageUploads> issueAccommodationImageUploads(
		@PathVariable
		Long accommodationId,
		@Validated(ListSizeFirst.class)
		@RequestBody
		ImageRequestDto.IssueImageUploads request,
		@CurrentMemberId
		Long memberId) {
		return ApiResponse.success(ImageResponseDto.IssueImageUploads.from(
			accommodationImageService.issueImageUploads(accommodationId, request.toNewImageUploads(), memberId)));
	}

	@PostMapping("/v1/accommodations/{accommodationId}/images")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<ImageResponseDto.ImageUploadResult> confirmAccommodationImages(
		@PathVariable
		Long accommodationId,
		@Validated(ListSizeFirst.class)
		@RequestBody
		ImageRequestDto.ConfirmImages request,
		@CurrentMemberId
		Long memberId) {
		List<StoredImage> attached = accommodationImageService.confirmImages(accommodationId, request.uploadIds(),
			memberId);
		ImageResponseDto.ImageUploadResult response = ImageResponseDto.ImageUploadResult.from(
			attached.stream().map(ImageResponseDto.ImageInfo::from).toList());

		return ApiResponse.success(response);
	}

	@DeleteMapping("/v1/accommodations/{accommodationId}/images/{imageId}")
	public ApiResponse<Void> deleteAccommodationImage(
		@PathVariable
		Long accommodationId,
		@PathVariable
		Long imageId,
		@CurrentMemberId
		Long memberId) {
		accommodationImageService.deleteImage(accommodationId, imageId, memberId);

		return ApiResponse.success();
	}

	@GetMapping("/v1/profile/host/accommodations")
	public ApiResponse<AccommodationResponseDto.HostAccommodationInfos> getHostAccommodations(
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@RequestParam(required = false)
		AccommodationStatus status,
		@CurrentMemberId
		Long memberId) {
		AccommodationResponseDto.HostAccommodationInfos response = AccommodationResponseDto.HostAccommodationInfos.from(
			accommodationQueryService.getMyAccommodations(memberId, request, status));
		return ApiResponse.success(response);
	}

	@GetMapping("/v1/profile/host/accommodations/{accommodationId}")
	public ApiResponse<AccommodationResponseDto.HostDetail> getHostAccommodationDetail(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long hostId) {
		AccommodationResponseDto.HostDetail response = AccommodationResponseDto.HostDetail.from(
			accommodationQueryService.getHostAccommodationDetail(accommodationId, hostId));

		return ApiResponse.success(response);
	}
}
