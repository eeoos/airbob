package kr.kro.airbob.core.domain.search.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import kr.kro.airbob.core.domain.search.AccommodationSearchVersion;

public interface AccommodationSearchVersionRepository extends JpaRepository<AccommodationSearchVersion, UUID> {

	/**
	 * 숙소의 검색 번호를 하나 올림(행이 없으면 1)
	 * 보류 중인 JPA 변경을 먼저 반영해 이 행의 잠금을 트랜잭션의 마지막 잠금으로 둠
	 */
	@Modifying(flushAutomatically = true)
	@Query(value = """
		INSERT INTO accommodation_search_version (accommodation_uid, version)
		VALUES (UUID_TO_BIN(:accommodationUid), 1)
		ON DUPLICATE KEY UPDATE version = version + 1
		""", nativeQuery = true)
	void increase(
		@Param("accommodationUid")
		String accommodationUid);
}
