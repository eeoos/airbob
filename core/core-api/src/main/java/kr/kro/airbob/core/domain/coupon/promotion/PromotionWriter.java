package kr.kro.airbob.core.domain.coupon.promotion;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.PromotionRepository;
import lombok.RequiredArgsConstructor;

/** 이벤트의 저장 구현 컴포넌트 */
@Component
@RequiredArgsConstructor
public class PromotionWriter {

	private final PromotionRepository promotionRepository;

	public Long create(Promotion promotion) {
		return promotionRepository.save(promotion).getId();
	}

	public void delete(Promotion promotion) {
		promotionRepository.delete(promotion);
	}
}
