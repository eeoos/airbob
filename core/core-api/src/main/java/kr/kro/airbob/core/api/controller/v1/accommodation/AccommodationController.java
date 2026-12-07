package kr.kro.airbob.core.api.controller.v1.accommodation;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class AccommodationController {

	private final AccommodationQueryService accommodationQueryService;

	@GetMapping("/v1/accommodations/{accommodationId}")
	public ApiResponse<AccommodationResponseDto.DetailInfo> getAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId(required = false)
		Long viewerId) {
		AccommodationResponseDto.DetailInfo response = AccommodationResponseDto.DetailInfo.from(
			accommodationQueryService.getAccommodation(accommodationId, viewerId));
		return ApiResponse.success(response);
	}

	@GetMapping("/v1/accommodations/{accommodationId}/availability")
	public ApiResponse<AccommodationResponseDto.Availability> getAccommodationAvailability(
		@PathVariable
		Long accommodationId) {
		AccommodationResponseDto.Availability response = AccommodationResponseDto.Availability.from(
			accommodationQueryService.getAccommodationAvailability(accommodationId));
		return ApiResponse.success(response);
	}
}
