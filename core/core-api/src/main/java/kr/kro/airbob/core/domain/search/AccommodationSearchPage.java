package kr.kro.airbob.core.domain.search;

import java.util.List;

/**
 * 숙소 검색 한 페이지
 * 크기는 PAGE_SIZE로 고정, 쪽 번호는 0부터 MAX_PAGE_NUMBER(14)까지
 * 전체 페이지 수는 요청할 수 있는 15쪽까지만 셈
 */
public record AccommodationSearchPage(
	List<AccommodationSearchItem> items,
	int pageSize,
	int currentPage,
	int totalPages,
	long totalElements,
	boolean hasNext) {

	public static final int PAGE_SIZE = 18;
	public static final int MAX_PAGE_NUMBER = 14;

	public AccommodationSearchPage {
		items = List.copyOf(items);
	}

	/**
	 * 검색을 실행하지 않았거나 결과가 없을 때
	 * 요청한 쪽 번호는 유지
	 */
	public static AccommodationSearchPage empty(int page) {
		return of(List.of(), page, 0);
	}

	public static AccommodationSearchPage of(List<AccommodationSearchItem> items, int page, long total) {
		int pages = (int)Math.min(Math.ceil((double)total / PAGE_SIZE), MAX_PAGE_NUMBER + 1);
		return new AccommodationSearchPage(items, PAGE_SIZE, page, pages, total, page < pages - 1);
	}
}
