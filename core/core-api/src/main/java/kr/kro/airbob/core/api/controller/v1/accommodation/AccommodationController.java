package kr.kro.airbob.core.api.controller.v1.accommodation;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import kr.kro.airbob.core.api.controller.v1.accommodation.response.AccommodationResponse;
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
	public ResponseEntity<ApiResponse<AccommodationResponse.DetailInfo>> getAccommodation(
		@PathVariable
		Long accommodationId,
		@CurrentMemberId(required = false)
		Long viewerId) {
		AccommodationResponse.DetailInfo response = AccommodationResponse.DetailInfo.from(
			accommodationQueryService.getAccommodation(accommodationId, viewerId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}

	@GetMapping("/v1/accommodations/{accommodationId}/availability")
	public ResponseEntity<ApiResponse<AccommodationResponse.Availability>> getAccommodationAvailability(
		@PathVariable
		Long accommodationId) {
		AccommodationResponse.Availability response = AccommodationResponse.Availability.from(
			accommodationQueryService.getAccommodationAvailability(accommodationId));
		return ResponseEntity.ok(ApiResponse.success(response));
	}
}
