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

	List<CouponIssueQuarantine> findAllByMemberIdInAndCouponIdIn(Collection<Long> memberIds,
		Collection<Long> couponIds);
}
