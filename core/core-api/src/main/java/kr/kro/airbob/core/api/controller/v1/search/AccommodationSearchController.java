package kr.kro.airbob.core.api.controller.v1.search;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder;

import jakarta.validation.Valid;
import kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto;
import kr.kro.airbob.core.api.controller.v1.search.response.AccommodationSearchResponseDto;
import kr.kro.airbob.core.api.security.CurrentMemberId;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.support.response.ApiResponse;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
public class AccommodationSearchController {

	// 검색 조건 DTO(Condition·MapBounds)가 받는 쿼리 이름
	private static final String[] QUERY_FIELDS = {"destination", "minPrice", "maxPrice", "checkIn", "checkOut",
		"adultOccupancy", "childOccupancy", "infantOccupancy", "petOccupancy", "page", "topLeftLat", "topLeftLng",
		"bottomRightLat", "bottomRightLng"};

	private final AccommodationSearchService accommodationSearchService;

	// 검색 조건 바인딩을 선언한 쿼리 이름으로 제한, 등록되지 않은 쿼리 이름(size·sort 포함)은 무시
	// @ModelAttribute가 함께 읽는 같은 이름의 HTTP 헤더도 차단
	// 같은 필드의 변형 표기(!destination, destination[])는 Spring 바인딩 규칙대로 그 필드에 바인딩
	@InitBinder
	void bindQueryFieldsOnly(ExtendedServletRequestDataBinder binder) {
		binder.setAllowedFields(QUERY_FIELDS);
		binder.setHeaderPredicate(header -> false);
	}

	@GetMapping("/v1/search/accommodations")
	public ApiResponse<AccommodationSearchResponseDto.AccommodationSearchInfos> getSearchResults(
		@Valid
		@ModelAttribute
		AccommodationSearchRequestDto.MapBounds mapBounds,
		@Valid
		@ModelAttribute
		AccommodationSearchRequestDto.Condition searchRequest,
		@CurrentMemberId(required = false)
		Long memberId) {

		AccommodationSearchResponseDto.AccommodationSearchInfos infos = AccommodationSearchResponseDto.AccommodationSearchInfos
			.from(
				accommodationSearchService.getSearchResults(searchRequest.toCondition(mapBounds),
					searchRequest.toPageNumber(), memberId));

		return ApiResponse.success(infos);
	}
}
