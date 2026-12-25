package kr.kro.airbob.core.api.controller.v1.coupon;

import java.util.concurrent.CompletableFuture;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.coupon.response.CouponResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.coupon.CouponIssueService;
import kr.kro.airbob.core.domain.coupon.CouponIssueStatusService;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.domain.coupon.MemberCouponFilterType;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 사용자 API, 캠페인·보유 쿠폰 조회와 선착순 발급, 발급 결과 확인
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class CouponController {

	private final CouponQueryService couponQueryService;
	private final CouponIssueService issueService;
	private final CouponIssueStatusService issueStatusService;

	@GetMapping("/v1/coupons")
	public ApiResponse<CouponResponseDto.CouponInfos> getCouponCampaigns(
		@CursorParam
		CursorRequest.CouponCampaignCursorPageRequest request) {
		CouponResponseDto.CouponInfos coupons = CouponResponseDto.CouponInfos
			.from(couponQueryService.getCouponCampaigns(request));
		return ApiResponse.success(coupons);
	}

	@GetMapping("/v1/members/me/coupons")
	public ApiResponse<CouponResponseDto.MemberCouponInfos> getMyCoupons(
		@CurrentMemberId
		Long memberId,
		@CursorParam
		CursorRequest.CursorPageRequest request,
		@RequestParam(required = false)
		MemberCouponFilterType filterType) {
		CouponResponseDto.MemberCouponInfos coupons = CouponResponseDto.MemberCouponInfos.from(
			couponQueryService.getMyCoupons(memberId, request, filterType));
		return ApiResponse.success(coupons);
	}

	@PostMapping("/v1/coupons/{couponId}/issue")
	@ResponseStatus(HttpStatus.CREATED)
	public CompletableFuture<ApiResponse<Void>> issueCoupon(
		@PathVariable
		Long couponId,
		@CurrentMemberId
		Long memberId) {
		return issueService.issue(couponId, memberId).thenApply(published -> ApiResponse.success());
	}

	@GetMapping("/v1/coupons/{couponId}/issue")
	public ApiResponse<CouponResponseDto.IssueStatus> getIssueStatus(
		@PathVariable
		Long couponId,
		@CurrentMemberId
		Long memberId) {
		return ApiResponse.success(
			new CouponResponseDto.IssueStatus(issueStatusService.getIssueStatus(couponId, memberId)));
	}
}
