package kr.kro.airbob.core.api.controller.v1.search.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import kr.kro.airbob.core.domain.search.AccommodationSearchPage;

@DisplayName("숙소 검색 응답 테스트")
class AccommodationSearchResponseDtoTest {

	@Test
	@DisplayName("빈 결과도 요청 페이지 번호에 맞는 이전 페이지 정보를 반환한다")
	void emptyPageKeepsRequestedPageMetadata() {
		AccommodationSearchResponseDto.PageInfo pageInfo = AccommodationSearchResponseDto.PageInfo
			.from(AccommodationSearchPage.empty(5));

		assertThat(pageInfo.currentPage()).isEqualTo(5);
		assertThat(pageInfo.isFirst()).isFalse();
		assertThat(pageInfo.isLast()).isTrue();
		assertThat(pageInfo.hasPrevious()).isTrue();
		assertThat(pageInfo.hasNext()).isFalse();
	}

	@ParameterizedTest(name = "{0}건, {1}쪽 → 전체 {2}쪽, 다음 쪽 {3}")
	@CsvSource({"0, 0, 0, false", "18, 0, 1, false", "19, 0, 2, true", "19, 1, 2, false", "270, 0, 15, true",
		"271, 0, 15, true", "100000, 13, 15, true", "100000, 14, 15, false"})
	@DisplayName("전체 페이지 수는 18건마다 한 쪽이되 요청할 수 있는 15쪽까지만 세고, 다음 쪽은 그 안에서만 있다고 답한다")
	void countsPagesUpToTheRequestableFifteen(long total, int page, int totalPages, boolean hasNext) {
		AccommodationSearchResponseDto.PageInfo pageInfo = AccommodationSearchResponseDto.PageInfo
			.from(AccommodationSearchPage.of(List.of(), page, total));

		assertThat(pageInfo.pageSize()).isEqualTo(18);
		assertThat(pageInfo.totalPages()).isEqualTo(totalPages);
		assertThat(pageInfo.totalElements()).isEqualTo(total);
		assertThat(pageInfo.hasNext()).isEqualTo(hasNext);
		assertThat(pageInfo.isLast()).isEqualTo(!hasNext);
	}
}
