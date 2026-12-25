package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.coupon.request.DailyCouponRequestDto;
import kr.kro.airbob.core.api.controller.v1.coupon.response.DailyCouponResponseDto;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyService;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponQueryService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 매일 여는 쿠폰 이벤트의 관리 API
 * ADMIN 전용, AdminAuthFilter가 /api/v1/admin/** 보호
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class DailyCouponAdminController {

	private final DailyCouponQueryService dailyCouponQueryService;
	private final DailyCouponPolicyService policyService;

	// 조회 기간 바인딩을 선언한 쿼리 이름으로 제한, from[0] 같은 등록되지 않은 이름은 무시
	// @ModelAttribute가 함께 읽는 같은 이름의 HTTP 헤더(To)도 차단
	@InitBinder
	void bindQueryFieldsOnly(ExtendedServletRequestDataBinder binder) {
		binder.setAllowedFields("from", "to");
		binder.setHeaderPredicate(header -> false);
	}

	@GetMapping("/v1/admin/daily-coupons")
	public ApiResponse<DailyCouponResponseDto.DailyCouponInfos> getDailyCoupons(
		@Valid
		@ModelAttribute
		DailyCouponRequestDto.Period period) {
		DailyCouponResponseDto.DailyCouponInfos response = DailyCouponResponseDto.DailyCouponInfos.from(
			dailyCouponQueryService.getDailyCoupons(period.from(), period.to()));
		return ApiResponse.success(response);
	}

	@GetMapping("/v1/admin/daily-coupons/policy")
	public ApiResponse<DailyCouponResponseDto.PolicyInfo> getPolicy() {
		return ApiResponse.success(DailyCouponResponseDto.PolicyInfo.from(policyService.getPolicy()));
	}

	@PatchMapping("/v1/admin/daily-coupons/policy")
	public ApiResponse<DailyCouponResponseDto.PolicyInfo> updatePolicy(
		@Valid
		@RequestBody
		DailyCouponRequestDto.PolicyUpdate request) {
		return ApiResponse.success(DailyCouponResponseDto.PolicyInfo.from(
			policyService.updatePolicy(request.toPatch())));
	}
}
