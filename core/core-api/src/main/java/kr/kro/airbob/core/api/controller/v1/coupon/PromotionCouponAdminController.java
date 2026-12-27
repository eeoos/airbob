package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.coupon.request.PromotionCouponRequestDto;
import kr.kro.airbob.core.api.controller.v1.coupon.response.PromotionCouponResponseDto;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 이벤트의 회차를 미리 만들고 조회하는 관리 API
 * ADMIN 전용, AdminAuthFilter가 /api/v1/admin/** 보호
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class PromotionCouponAdminController {

	private final PromotionCouponService promotionCouponService;

	// 조회 기간 바인딩을 선언한 쿼리 이름으로 제한, from[0] 같은 등록되지 않은 이름은 무시
	// @ModelAttribute가 함께 읽는 같은 이름의 HTTP 헤더(To)도 차단
	@InitBinder("period")
	void bindQueryFieldsOnly(ExtendedServletRequestDataBinder binder) {
		binder.setAllowedFields("from", "to");
		binder.setHeaderPredicate(header -> false);
	}

	@PostMapping("/v1/admin/promotions/{promotionId}/coupons")
	@ResponseStatus(HttpStatus.CREATED)
	public ApiResponse<PromotionCouponResponseDto.Create> createCoupon(
		@PathVariable
		Long promotionId,
		@Valid
		@RequestBody
		PromotionCouponRequestDto.Create request) {
		Long id = promotionCouponService.createCoupon(promotionId, request.toNewPromotionCoupon());
		return ApiResponse.success(new PromotionCouponResponseDto.Create(id));
	}

	@GetMapping("/v1/admin/promotions/{promotionId}/coupons")
	public ApiResponse<PromotionCouponResponseDto.CouponInfos> getCoupons(
		@PathVariable
		Long promotionId,
		@Valid
		@ModelAttribute
		PromotionCouponRequestDto.Period period) {
		return ApiResponse.success(PromotionCouponResponseDto.CouponInfos.from(
			promotionCouponService.getCoupons(promotionId, period.from(), period.to())));
	}
}
