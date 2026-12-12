package kr.kro.airbob.core.domain.wishlist.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodation;
import kr.kro.airbob.core.domain.wishlist.WishlistStatus;
import kr.kro.airbob.core.domain.wishlist.repository.projection.WishlistAccommodationOwnerProjection;
import kr.kro.airbob.core.domain.wishlist.repository.projection.WishlistThumbnailProjection;
import kr.kro.airbob.core.domain.wishlist.repository.querydsl.WishlistAccommodationRepositoryCustom;

@Repository
public interface WishlistAccommodationRepository extends JpaRepository<WishlistAccommodation, Long>,
	WishlistAccommodationRepositoryCustom {

	interface MembershipProjection {
		Long getAnyMembership();

		Long getTargetWishlist();

		Long getTargetMembership();
	}

	@Query(value = """
		SELECT
			CAST(EXISTS (
				SELECT 1 FROM wishlist_accommodation wa
				JOIN wishlist w ON w.id = wa.wishlist_id
				JOIN accommodation a ON a.id = wa.accommodation_id AND a.status = 'PUBLISHED'
				WHERE w.member_id = :memberId AND w.status = 'ACTIVE'
					AND wa.accommodation_id = :accommodationId
			) AS SIGNED) AS anyMembership,
			CAST(EXISTS (
				SELECT 1 FROM wishlist w
				WHERE w.id = :wishlistId AND w.member_id = :memberId AND w.status = 'ACTIVE'
			) AS SIGNED) AS targetWishlist,
			CAST(EXISTS (
				SELECT 1 FROM wishlist_accommodation wa
				JOIN wishlist w ON w.id = wa.wishlist_id
				JOIN accommodation a ON a.id = wa.accommodation_id AND a.status = 'PUBLISHED'
				WHERE w.id = :wishlistId AND w.member_id = :memberId AND w.status = 'ACTIVE'
					AND wa.accommodation_id = :accommodationId
			) AS SIGNED) AS targetMembership
		""", nativeQuery = true)
	MembershipProjection findMembership(
		@Param("memberId")
		Long memberId,
		@Param("accommodationId")
		Long accommodationId,
		@Param("wishlistId")
		Long wishlistId);

	@Query("""
		select new kr.kro.airbob.core.domain.wishlist.repository.projection.WishlistAccommodationOwnerProjection(
			wa.wishlist.id, wa.wishlist.member.id)
		from WishlistAccommodation wa
		where wa.id = :id
		""")
	Optional<WishlistAccommodationOwnerProjection> findOwnerById(
		@Param("id")
		Long id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select wa from WishlistAccommodation wa where wa.id = :id")
	Optional<WishlistAccommodation> findByIdForUpdate(
		@Param("id")
		Long id);

	/**
	 * 목록마다 게시되고 사진이 있는 숙소 중 가장 최근에 추가한(같은 시각이면 연결 ID가 큰) 숙소의 사진
	 * 목록별 하위 쿼리가 최신 순서에서 조건을 만족하는 첫 건만 고름
	 */
	@Query(value = """
		SELECT w.id AS wishlistId,
			(SELECT a.thumbnail_url
			FROM wishlist_accommodation wa
			JOIN accommodation a ON a.id = wa.accommodation_id
			WHERE wa.wishlist_id = w.id AND a.status = 'PUBLISHED' AND a.thumbnail_url IS NOT NULL
			ORDER BY wa.created_at DESC, wa.id DESC
			LIMIT 1) AS thumbnailUrl
		FROM wishlist w
		WHERE w.id IN (:wishlistIds)
		""", nativeQuery = true)
	List<WishlistThumbnailProjection> findThumbnails(
		@Param("wishlistIds")
		Collection<Long> wishlistIds);

	/** 연결 엔티티를 읽지 않는 일괄 삭제, 호출자가 부모 위시리스트를 잠근 상태 */
	@Modifying
	@Query("delete from WishlistAccommodation wa where wa.wishlist.id = :wishlistId")
	void deleteAllByWishlistId(
		@Param("wishlistId")
		Long wishlistId);

	/**
	 * 목록에 같은 숙소의 연결이 있는지 현재 읽기(FOR SHARE)로 셈
	 * 호출자가 부모 위시리스트를 잠근 상태, 잠금을 기다리는 동안 다른 트랜잭션이 커밋한 연결까지 봄
	 * 앞선 잠금 없는 소유 확인이 만든 RR 스냅샷으로는 그 연결이 보이지 않음
	 */
	@Query(value = """
		SELECT COUNT(*) FROM wishlist_accommodation
		WHERE wishlist_id = :wishlistId AND accommodation_id = :accommodationId
		FOR SHARE
		""", nativeQuery = true)
	long countByWishlistIdAndAccommodationIdForShare(
		@Param("wishlistId")
		Long wishlistId,
		@Param("accommodationId")
		Long accommodationId);

	@Query("""
		select count(wa) > 0
		from WishlistAccommodation wa
		where wa.wishlist.member.id = :memberId and wa.wishlist.status = :wishlistStatus
			and wa.accommodation.id = :accommodationId and wa.accommodation.status = :accommodationStatus
		""")
	boolean existsByMemberAndAccommodation(
		@Param("memberId")
		Long memberId,
		@Param("accommodationId")
		Long accommodationId,
		@Param("wishlistStatus")
		WishlistStatus wishlistStatus,
		@Param("accommodationStatus")
		AccommodationStatus accommodationStatus);
}
