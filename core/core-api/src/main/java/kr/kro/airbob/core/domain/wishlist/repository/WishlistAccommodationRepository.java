package kr.kro.airbob.core.domain.wishlist.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.wishlist.WishlistAccommodation;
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

	@Query("select wa.wishlist.id from WishlistAccommodation wa where wa.id = :id and wa.wishlist.member.id = :memberId")
	Optional<Long> findWishlistIdByIdAndMemberId(
		@Param("id")
		Long id,
		@Param("memberId")
		Long memberId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select wa from WishlistAccommodation wa where wa.id = :id")
	Optional<WishlistAccommodation> findByIdForUpdate(
		@Param("id")
		Long id);

	// 대표 숙소 재선정용: 위시리스트에 가장 최근에 추가된 숙소 id(없으면 null)
	// 부모 목록 잠금 이후 현재 남은 연결로 대표 선정(RR의 이전 스냅샷 재사용 방지)
	// Hibernate 7은 FK 속성만 고르는 잠금 쿼리를 만들다 내부 assert에 걸려 Hibernate 6.6이 만들던 SQL을 네이티브로 둠
	@Query(value = """
		SELECT accommodation_id
		FROM wishlist_accommodation
		WHERE wishlist_id = :wishlistId
		ORDER BY created_at DESC, id DESC
		LIMIT 1
		FOR UPDATE
		""", nativeQuery = true)
	Long findLatestAccommodationId(
		@Param("wishlistId")
		Long wishlistId);

	List<WishlistAccommodation> findAllByWishlistId(Long wishlistId);

	boolean existsByWishlistIdAndAccommodationId(Long wishlistId, Long accommodationId);

	boolean existsByWishlistMemberIdAndAccommodationId(Long memberId, Long accommodationId);
}
