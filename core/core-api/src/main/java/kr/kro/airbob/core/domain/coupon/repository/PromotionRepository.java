package kr.kro.airbob.core.domain.coupon.repository;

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

	List<Promotion> findAllByOrderByDisplayOrderAscIdDesc();

	@Query("select max(p.displayOrder) from Promotion p")
	Optional<Integer> findMaxDisplayOrder();
}
