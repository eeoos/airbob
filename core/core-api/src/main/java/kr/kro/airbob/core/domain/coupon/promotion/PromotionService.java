package kr.kro.airbob.core.domain.coupon.promotion;

import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

/** 관리자의 이벤트 만들기, 조회, 수정 */
@Service
@RequiredArgsConstructor
public class PromotionService {

	private final PromotionReader promotionReader;
	private final PromotionWriter promotionWriter;

	@Transactional
	public Long createPromotion(NewPromotion newPromotion) {
		Promotion promotion = Promotion.of(newPromotion, promotionReader.readNextDisplayOrder());
		promotion.validateConfiguration();
		return promotionWriter.create(promotion);
	}

	@Transactional(readOnly = true)
	public List<PromotionDetail> getPromotions() {
		return promotionReader.readAll().stream().map(PromotionDetail::from).toList();
	}

	@Transactional(readOnly = true)
	public PromotionDetail getPromotion(Long promotionId) {
		return PromotionDetail.from(promotionReader.read(promotionId));
	}

	/** 이벤트 행을 잠근 뒤 읽은 값에 합쳐, 동시에 온 수정이 서로의 변경을 지우지 않음 */
	@Transactional
	public PromotionDetail updatePromotion(Long promotionId, PromotionPatch patch) {
		Promotion promotion = promotionReader.readForUpdate(promotionId);
		promotion.update(patch);
		promotion.validateConfiguration();
		return PromotionDetail.from(promotion);
	}
}
