package kr.kro.airbob.core.domain.coupon.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.coupon.promotion.Promotion;

@Repository
public interface PromotionRepository extends JpaRepository<Promotion, Long> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from Promotion p where p.id = :id")
	Optional<Promotion> findByIdForUpdate(
		@Param("id")
		Long id);

	/**
	 * 회차가 속한 이벤트의 행만 FOR SHARE로 잠금, 없는 회차면 빈 값
	 * 이벤트를 찾는 하위 조회는 잠그지 않고 읽어 스냅숏을 먼저 만듦
	 * 잠금을 기다리는 사이 커밋된 값을 이어서 잠그지 않고 읽을 트랜잭션은 READ_COMMITTED여야 함
	 */
	@Lock(LockModeType.PESSIMISTIC_READ)
	@Query("select p from Promotion p where p.id = (select c.promotionId from Coupon c where c.id = :couponId)")
	Optional<Promotion> findByCouponIdForShare(
		@Param("couponId")
		Long couponId);

	/** 다른 트랜잭션이 잡은 이벤트는 없는 이벤트처럼 빈 값 */
	@Query(value = """
		select *
		from promotion
		where id = (select promotion_id from coupon where id = :couponId)
		for share skip locked
		""", nativeQuery = true)
	Optional<Promotion> findByCouponIdForShareSkipLocked(
		@Param("couponId")
		Long couponId);

	@Query("""
		select p.id
		from Promotion p
		where p.isActive = true
		  and p.startDate <= :date
		  and p.endDate >= :date
		order by p.id
		""")
	List<Long> findActiveIdsOpenOn(
		@Param("date")
		LocalDate date);

	@Query("""
		select p
		from Promotion p
		where p.isActive = true
		  and p.endDate >= :date
		order by p.displayOrder, p.id desc
		""")
	List<Promotion> findAllActiveNotEndedOn(
		@Param("date")
		LocalDate date);

	List<Promotion> findAllByOrderByDisplayOrderAscIdDesc();

	@Query("select max(p.displayOrder) from Promotion p")
	Optional<Integer> findMaxDisplayOrder();
}
