package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.coupon.response.PromotionResponseDto;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionQueryService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 회원과 비회원의 쿠폰 이벤트 조회 API
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class PromotionController {

	private final PromotionQueryService promotionQueryService;

	@GetMapping("/v1/promotions")
	public ApiResponse<PromotionResponseDto.PublicPromotionInfos> getPromotions() {
		return ApiResponse.success(
			PromotionResponseDto.PublicPromotionInfos.from(promotionQueryService.getPromotions()));
	}

	@GetMapping("/v1/promotions/{promotionId}")
	public ApiResponse<PromotionResponseDto.PublicPromotionDetailInfo> getPromotion(
		@PathVariable
		Long promotionId) {
		return ApiResponse.success(
			PromotionResponseDto.PublicPromotionDetailInfo.from(promotionQueryService.getPromotion(promotionId)));
	}
}
