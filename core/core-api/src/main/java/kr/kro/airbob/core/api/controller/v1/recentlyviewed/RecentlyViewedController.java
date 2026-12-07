package kr.kro.airbob.core.api.controller.v1.recentlyviewed;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.recentlyviewed.RecentlyViewedService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@Slf4j
@RequiredArgsConstructor
@RequestMapping("/api")
public class RecentlyViewedController {

	private final RecentlyViewedService recentlyViewedService;

	@PostMapping("/v1/members/recently-viewed/{accommodationId}")
	public ApiResponse<Void> addRecentlyViewed(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		recentlyViewedService.addRecentlyViewed(accommodationId, memberId);
		return ApiResponse.success();
	}

	@DeleteMapping("/v1/members/recently-viewed/{accommodationId}")
	public ApiResponse<Void> removeRecentlyViewed(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId
		Long memberId) {
		recentlyViewedService.removeRecentlyViewed(accommodationId, memberId);
		return ApiResponse.success();
	}

	@GetMapping("/v1/members/recently-viewed")
	public ApiResponse<RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos> getRecentlyViewed(
		@CurrentMemberId
		Long memberId) {
		RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos response = RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos
			.from(recentlyViewedService.getRecentlyViewed(memberId));
		return ApiResponse.success(response);

	}
}
