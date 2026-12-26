package kr.kro.airbob.core.domain.coupon.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import kr.kro.airbob.core.domain.coupon.promotion.Promotion;

@Repository
public interface PromotionRepository extends JpaRepository<Promotion, Long> {
}
