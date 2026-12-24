package kr.kro.airbob.core.api.controller.v1.coupon;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.coupon.request.CouponRequestDto;
import kr.kro.airbob.core.api.controller.v1.coupon.response.CouponResponseDto;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceRebuildService;
import kr.kro.airbob.core.domain.coupon.CouponIssueCancelService;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.CouponIssueRepublishService;
import kr.kro.airbob.core.domain.coupon.CouponQueryService;
import kr.kro.airbob.core.support.cursor.annotation.CursorParam;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

/**
 * 쿠폰 발급 복구 API
 * ADMIN 전용, AdminAuthFilter가 /api/v1/admin/** 보호
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class CouponIssuanceAdminController {

	private final CouponQueryService couponQueryService;
	private final CouponIssueRepublishService republishService;
	private final CouponIssueCancelService cancelService;
	private final CouponIssuanceRebuildService rebuildService;

	@GetMapping("/v1/admin/coupon-issuance/quarantines")
	public ApiResponse<CouponResponseDto.IssueQuarantineInfos> getIssueQuarantines(
		@CursorParam
		CursorRequest.CursorPageRequest cursorRequest,
		@RequestParam(required = false)
		CouponIssueQuarantineStatus status) {
		CouponResponseDto.IssueQuarantineInfos response = CouponResponseDto.IssueQuarantineInfos.from(
			couponQueryService.getIssueQuarantines(status, cursorRequest));
		return ApiResponse.success(response);
	}

	@PostMapping("/v1/admin/coupon-issuance/quarantines/{quarantineId}/retry")
	public ApiResponse<Void> retryQuarantinedIssue(
		@PathVariable
		Long quarantineId) {
		republishService.retry(quarantineId);
		return ApiResponse.success();
	}

	@PostMapping("/v1/admin/coupon-issuance/quarantines/{quarantineId}/cancel")
	public ApiResponse<Void> cancelQuarantinedIssue(
		@PathVariable
		Long quarantineId,
		@Valid
		@RequestBody
		CouponRequestDto.CancelIssue request) {
		cancelService.cancel(quarantineId, request.reason());
		return ApiResponse.success();
	}

	@PostMapping("/v1/admin/coupon-issuance/rebuild")
	public ApiResponse<Void> rebuild() {
		rebuildService.rebuild();
		return ApiResponse.success();
	}
}
