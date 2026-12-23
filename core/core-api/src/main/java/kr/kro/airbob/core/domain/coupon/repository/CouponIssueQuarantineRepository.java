package kr.kro.airbob.core.domain.coupon.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantine;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineStatus;

@Repository
public interface CouponIssueQuarantineRepository extends JpaRepository<CouponIssueQuarantine, Long> {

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

	/** 캠페인 열의 색인이 없어 표 전체가 잠김, 격리는 드문 일이라 행이 적고 발급과 저장은 이 잠금을 기다리지 않음 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select q from CouponIssueQuarantine q where q.couponId = :couponId order by q.id")
	List<CouponIssueQuarantine> findAllByCouponIdForUpdate(
		@Param("couponId")
		Long couponId);

	boolean existsByCouponIdInAndStatus(Collection<Long> couponIds, CouponIssueQuarantineStatus status);

	List<CouponIssueQuarantine> findAllByMemberIdInAndCouponIdIn(Collection<Long> memberIds,
		Collection<Long> couponIds);
}
