package kr.kro.airbob.core.domain.accommodation.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import kr.kro.airbob.core.domain.accommodation.AccommodationAmenity;
import kr.kro.airbob.core.domain.accommodation.repository.projection.AccommodationAmenityProjection;

public interface AccommodationAmenityRepository extends JpaRepository<AccommodationAmenity, Long> {

	/**
	 * 상세 응답의 편의시설 목록, 저장 순서(id) 고정
	 * 정렬이 없으면 순서가 인덱스를 따라가 V41의 유일 키(숙소, 코드) 뒤 코드순으로 바뀌던 문제
	 */
	@Query("""
		select new kr.kro.airbob.core.domain.accommodation.repository.projection.AccommodationAmenityProjection(
		    amenity.amenityCode, amenity.count)
		from AccommodationAmenity amenity where amenity.accommodation.id = :accommodationId
		order by amenity.id
		""")
	List<AccommodationAmenityProjection> findDetailAmenitiesByAccommodationId(
		@Param("accommodationId")
		Long accommodationId);

	List<AccommodationAmenity> findAllByAccommodationAccommodationUid(UUID accommodationUid);

	@Modifying
	@Query("DELETE FROM AccommodationAmenity amenity WHERE amenity.accommodation.id = :accommodationId")
	int deleteByAccommodationIdInBulk(
		@Param("accommodationId")
		Long accommodationId);
}
