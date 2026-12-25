package kr.kro.airbob.core.domain.coupon.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import jakarta.persistence.LockModeType;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicy;

@Repository
public interface DailyCouponPolicyRepository extends JpaRepository<DailyCouponPolicy, Long> {

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from DailyCouponPolicy p where p.id = :id")
	Optional<DailyCouponPolicy> findByIdForUpdate(
		@Param("id")
		Long id);
}
