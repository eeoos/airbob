package kr.kro.airbob.core.api.controller.v1.search;

import static kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto.DEFAULT_PAGE_SIZE;
import static kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto.MAX_PAGE_NUMBER;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

	private final AccommodationSearchService accommodationSearchService;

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
