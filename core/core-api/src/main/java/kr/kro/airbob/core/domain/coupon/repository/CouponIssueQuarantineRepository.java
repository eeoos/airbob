package kr.kro.airbob.core.domain.coupon.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantine;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;
import kr.kro.airbob.core.domain.coupon.repository.querydsl.CouponIssueQuarantineRepositoryCustom;

@Repository
public interface CouponIssueQuarantineRepository
	extends JpaRepository<CouponIssueQuarantine, Long>, CouponIssueQuarantineRepositoryCustom {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("""
		select q
		from CouponIssueQuarantine q
		where q.memberId = :memberId
		  and q.couponId = :couponId
		  and q.issuedAt = :issuedAt
		""")
	Optional<CouponIssueQuarantine> findByIssueForUpdate(
		@Param("memberId")
		Long memberId,
		@Param("couponId")
		Long couponId,
		@Param("issuedAt")
		Instant issuedAt);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select q from CouponIssueQuarantine q where q.id = :id")
	Optional<CouponIssueQuarantine> findByIdForUpdate(
		@Param("id")
		Long id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select q from CouponIssueQuarantine q where q.id in :ids order by q.id")
	List<CouponIssueQuarantine> findAllByIdForUpdate(
		@Param("ids")
		Collection<Long> ids);

	/** 다시 저장을 기다리는 발급 가운데 발행 시각이 된 것, 오래된 순서 */
	@Query("""
		select q.id
		from CouponIssueQuarantine q
		where q.status = kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus.RETRYING
		  and q.nextPublishAt <= :now
		order by q.nextPublishAt, q.id
		""")
	List<Long> findPublishDueIds(
		@Param("now")
		Instant now,
		Limit limit);

	@Query("select distinct q.couponId from CouponIssueQuarantine q where q.status = :status")
	List<Long> findCouponIdsByStatus(
		@Param("status")
		CouponIssueQuarantineStatus status);

	/** 캠페인 열의 색인이 없어 표 전체가 잠김, 격리는 드문 일이라 행이 적고 발급과 저장은 이 잠금을 기다리지 않음 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select q from CouponIssueQuarantine q where q.couponId = :couponId order by q.id")
	List<CouponIssueQuarantine> findAllByCouponIdForUpdate(
		@Param("couponId")
		Long couponId);

	long countByStatus(CouponIssueQuarantineStatus status);

	boolean existsByMemberIdAndCouponIdAndStatusIn(Long memberId, Long couponId,
		Collection<CouponIssueQuarantineStatus> statuses);

	boolean existsByCouponIdInAndStatus(Collection<Long> couponIds, CouponIssueQuarantineStatus status);

	List<CouponIssueQuarantine> findAllByMemberIdInAndCouponIdIn(Collection<Long> memberIds,
		Collection<Long> couponIds);
}
