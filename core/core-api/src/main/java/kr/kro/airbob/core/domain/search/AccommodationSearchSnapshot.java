package kr.kro.airbob.core.domain.search;

import java.util.Optional;

/**
 * 한 시점에 읽은 숙소의 검색 번호와 검색 문서
 * 게시 중단·삭제 숙소의 문서는 id·status만 담은 숨김 문서
 * 문서가 없으면 숙소 행이 없는 UID, 번호가 없으면 0
 */
public record AccommodationSearchSnapshot(
	long version,
	Optional<AccommodationDocument> document) {
}
