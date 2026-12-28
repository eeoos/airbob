package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.multipart.MultipartFile;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.coupon.request.PromotionRequestDto;
import kr.kro.airbob.core.api.controller.v1.coupon.response.PromotionResponseDto;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionImageService;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 이벤트 관리 API
 * ADMIN 전용, AdminAuthFilter가 /api/v1/admin/** 보호
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class PromotionAdminController {

	private final PromotionService promotionService;
	private final PromotionImageService promotionImageService;

	@PostMapping("/v1/admin/promotions")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<PromotionResponseDto.Create> createPromotion(
		@Valid
		@RequestBody
		PromotionRequestDto.Create request) {
		Long id = promotionService.createPromotion(request.toNewPromotion());
		return ApiResponse.success(new PromotionResponseDto.Create(id));
	}

	@GetMapping("/v1/admin/promotions")
	public ApiResponse<PromotionResponseDto.PromotionInfos> getPromotions() {
		return ApiResponse.success(PromotionResponseDto.PromotionInfos.from(promotionService.getPromotions()));
	}

	@GetMapping("/v1/admin/promotions/{promotionId}")
	public ApiResponse<PromotionResponseDto.PromotionDetailInfo> getPromotion(
		@PathVariable
		Long promotionId) {
		return ApiResponse.success(
			PromotionResponseDto.PromotionDetailInfo.from(promotionService.getPromotion(promotionId)));
	}

	@PatchMapping("/v1/admin/promotions/{promotionId}")
	public ApiResponse<PromotionResponseDto.PromotionDetailInfo> updatePromotion(
		@PathVariable
		Long promotionId,
		@Valid
		@RequestBody
		PromotionRequestDto.Update request) {
		return ApiResponse.success(PromotionResponseDto.PromotionDetailInfo.from(
			promotionService.updatePromotion(promotionId, request.toPatch())));
	}

	@DeleteMapping("/v1/admin/promotions/{promotionId}")
	public ApiResponse<Void> deletePromotion(
		@PathVariable
		Long promotionId) {
		promotionService.deletePromotion(promotionId);
		return ApiResponse.success();
	}

	@PostMapping("/v1/admin/promotions/{promotionId}/image/uploads")
	public ApiResponse<PromotionResponseDto.IssueImageUpload> issueImageUpload(
		@PathVariable
		Long promotionId,
		@Valid
		@RequestBody
		PromotionRequestDto.IssueImageUpload request) {
		return ApiResponse.success(PromotionResponseDto.IssueImageUpload.from(
			promotionImageService.issueImageUpload(promotionId, request.toNewImageUpload())));
	}

	@PostMapping(value = "/v1/admin/promotions/{promotionId}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<PromotionResponseDto.UploadImage> uploadImage(
		@PathVariable
		Long promotionId,
		@RequestParam("image")
		MultipartFile image) {
		return ApiResponse.success(
			new PromotionResponseDto.UploadImage(promotionImageService.uploadImage(promotionId, image)));
	}
}
