package kr.kro.airbob.core.domain.coupon.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponSavedCount;

@Repository
public interface CouponRepository extends JpaRepository<Coupon, Long> {

	@Query(value = "select utc_timestamp(6)", nativeQuery = true)
	LocalDateTime findDatabaseUtcNow();

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Coupon c where c.id = :id")
	Optional<Coupon> findByIdForUpdate(
		@Param("id")
		Long id);

	/** 다른 트랜잭션이 잡은 행은 없는 행처럼 빈 값 */
	@Query(value = "select * from coupon where id = :id for update skip locked", nativeQuery = true)
	Optional<Coupon> findByIdForUpdateSkipLocked(
		@Param("id")
		Long id);

	/** 켜진 이벤트의 회차, 이벤트가 꺼졌으면 없는 회차처럼 빈 값 */
	@Query("select c from Coupon c join Promotion p on p.id = c.promotionId where c.id = :id and p.isActive = true")
	Optional<Coupon> findByIdInActivePromotion(
		@Param("id")
		Long id);

	/** 활성이고 재고가 준비됐으며 발급이 끝나지 않은 캠페인, 꺼진 이벤트의 캠페인 포함 */
	@Query("""
		select c
		from Coupon c
		where c.isActive = true
		  and c.stockPreparedAt is not null
		  and c.issueEndAt > :now
		order by c.id
		""")
	List<Coupon> findAllNeedingIssuanceRecordAt(
		@Param("now")
		LocalDateTime now);

	/** 이벤트의 회차 가운데 활성이고 재고가 준비됐으며 발급이 끝나지 않은 것, ID 순서 */
	@Query("""
		select c.id
		from Coupon c
		where c.promotionId = :promotionId
		  and c.isActive = true
		  and c.stockPreparedAt is not null
		  and c.issueEndAt > :now
		order by c.id
		""")
	List<Long> findUnendedIdsByPromotionId(
		@Param("promotionId")
		Long promotionId,
		@Param("now")
		LocalDateTime now);

	List<Coupon> findAllByPromotionIdAndEventDateBetweenOrderByEventDate(Long promotionId, LocalDate from,
		LocalDate to);

	List<Coupon> findAllByPromotionIdAndEventDateGreaterThanEqual(Long promotionId, LocalDate from);

	Optional<Coupon> findByPromotionIdAndEventDate(Long promotionId, LocalDate eventDate);

	boolean existsByPromotionId(Long promotionId);

	/** 저장된 발급이 없는 회차는 행이 없어 빈 값 */
	@Query("select s.savedCount from CouponSavedCount s where s.couponId = :couponId")
	Optional<Integer> findSavedCount(
		@Param("couponId")
		Long couponId);

	/** 저장된 발급이 없는 회차는 결과에도 없음 */
	@Query("select s from CouponSavedCount s where s.couponId in :couponIds")
	List<CouponSavedCount> findSavedCounts(
		@Param("couponIds")
		List<Long> couponIds);

	/** 이벤트의 그날부터(그날 포함)의 회차 날짜, 오름차순 */
	@Query("""
		select c.eventDate
		from Coupon c
		where c.promotionId = :promotionId
		  and c.eventDate >= :from
		order by c.eventDate
		""")
	List<LocalDate> findEventDatesFrom(
		@Param("promotionId")
		Long promotionId,
		@Param("from")
		LocalDate from);

	@Query("""
		select count(c) > 0
		from Coupon c
		where c.promotionId = :promotionId
		  and (c.eventDate < :startDate or c.eventDate > :endDate)
		""")
	boolean existsOutsidePeriod(
		@Param("promotionId")
		Long promotionId,
		@Param("startDate")
		LocalDate startDate,
		@Param("endDate")
		LocalDate endDate);

	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select c from Coupon c where c.id = :id")
	Optional<Coupon> findByIdForShare(
		@Param("id")
		Long id);

}
