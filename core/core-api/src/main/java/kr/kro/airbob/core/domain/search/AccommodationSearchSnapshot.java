package kr.kro.airbob.core.domain.search;

import java.util.Optional;

/**
 * 한 시점에 읽은 숙소의 검색 번호와 검색 문서
 * 문서가 없으면 게시 숙소가 아니거나 없는 숙소, 번호가 없으면 0
 */
public record AccommodationSearchSnapshot(
	long version,
	Optional<AccommodationDocument> document) {
}
