package kr.kro.airbob.core.api.controller.v1.search;

import static kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto.DEFAULT_PAGE_SIZE;
import static kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto.MAX_PAGE_NUMBER;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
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
		"adultOccupancy", "childOccupancy", "infantOccupancy", "petOccupancy", "amenityTypes", "accommodationTypes",
		"topLeftLat", "topLeftLng", "bottomRightLat", "bottomRightLng"};

	private final AccommodationSearchService accommodationSearchService;

	// 검색 조건 바인딩을 선언한 필드로 제한
	// 인덱스 표기(amenityTypes[300])는 바인더가 목록을 자동으로 늘리다 한도(256)를 넘어 500을 내서 차단
	// @ModelAttribute가 함께 읽는 같은 이름의 HTTP 헤더도 차단
	// 같은 필드의 변형 표기(!destination, destination[])는 아직 바인딩됨, 등록되지 않은 쿼리 거절(결정 J3) 때 쿼리 이름을 직접 검사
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
		@PageableDefault(size = DEFAULT_PAGE_SIZE, page = 0)
		Pageable pageable,
		@CurrentMemberId(required = false)
		Long memberId) {

		if (pageable.getPageNumber() > MAX_PAGE_NUMBER) {
			pageable = PageRequest.of(MAX_PAGE_NUMBER, DEFAULT_PAGE_SIZE);
		}

		if (pageable.getPageSize() != DEFAULT_PAGE_SIZE) {
			pageable = PageRequest.of(pageable.getPageNumber(), DEFAULT_PAGE_SIZE);
		}

		AccommodationSearchResponseDto.AccommodationSearchInfos infos = AccommodationSearchResponseDto.AccommodationSearchInfos
			.from(
				accommodationSearchService.getSearchResults(searchRequest.toCondition(mapBounds), pageable,
					memberId));

		return ApiResponse.success(infos);
	}
}
