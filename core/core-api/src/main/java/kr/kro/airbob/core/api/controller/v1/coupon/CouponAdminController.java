package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.coupon.request.CouponRequestDto;
import kr.kro.airbob.core.domain.coupon.CouponService;
import kr.kro.airbob.core.domain.coupon.CouponStockPreparationService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 관리 API
 * ADMIN 전용, AdminAuthFilter가 /api/v1/admin/** 보호
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class CouponAdminController {

	private final CouponService couponService;
	private final CouponStockPreparationService preparationService;

	@PatchMapping("/v1/admin/coupons/{couponId}/quantity")
	public ApiResponse<Void> changeQuantity(
		@PathVariable
		Long couponId,
		@Valid
		@RequestBody
		CouponRequestDto.Quantity request) {
		couponService.changeQuantity(couponId, request.totalQuantity());
		return ApiResponse.success();
	}

	@PatchMapping("/v1/admin/coupons/{couponId}")
	public ApiResponse<Void> updateCoupon(
		@Valid
		@RequestBody
		CouponRequestDto.Update request,
		@PathVariable
		Long couponId) {
		couponService.updateCoupon(request.toPatch(), couponId);
		return ApiResponse.success();
	}

	@DeleteMapping("/v1/admin/coupons/{couponId}")
	public ApiResponse<Void> deleteCoupon(
		@PathVariable
		Long couponId) {
		couponService.deleteCoupon(couponId);
		return ApiResponse.success();
	}

	@PostMapping("/v1/admin/coupons/{couponId}/stock/prepare")
	public ApiResponse<Void> prepareStock(
		@PathVariable
		Long couponId) {
		preparationService.prepare(couponId);
		return ApiResponse.success();
	}
}
