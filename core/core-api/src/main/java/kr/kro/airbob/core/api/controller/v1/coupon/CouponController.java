package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.coupon.response.CouponResponse;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.domain.coupon.CouponSkipLockedIssueService;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 사용자 API. 캠페인·보유 쿠폰 조회 및 선착순 발급.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class CouponController {

	private final CouponQueryService couponQueryService;
	private final CouponSkipLockedIssueService issueService;

	@GetMapping("/v1/coupons")
	public ResponseEntity<ApiResponse<CouponResponse.CouponInfos>> getCouponCampaigns(
		@CursorParam
		CursorRequest.CouponCampaignCursorPageRequest request) {
		CouponResponse.CouponInfos coupons = CouponResponse.CouponInfos
			.from(couponQueryService.getCouponCampaigns(request));
		return ResponseEntity.ok(ApiResponse.success(coupons));
	}

	@GetMapping("/v1/members/me/coupons")
	public ResponseEntity<ApiResponse<CouponResponse.MemberCouponInfos>> getMyCoupons(
		@CurrentMemberId
		Long memberId,
		@CursorParam
		CursorRequest.CursorPageRequest request) {
		CouponResponse.MemberCouponInfos coupons = CouponResponse.MemberCouponInfos.from(
			couponQueryService.getMyCoupons(memberId, request));
		return ResponseEntity.ok(ApiResponse.success(coupons));
	}

	@PostMapping("/v1/coupons/{couponId}/issue")
	public ResponseEntity<ApiResponse<Void>> issueCoupon(
		@PathVariable
		Long couponId,
		@CurrentMemberId
		Long memberId) {
		issueService.issue(couponId, memberId);
		return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success());
	}
}
