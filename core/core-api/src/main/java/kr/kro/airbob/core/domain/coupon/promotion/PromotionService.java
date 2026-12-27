package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 관리자의 이벤트 만들기, 조회, 수정 */
@Service
@RequiredArgsConstructor
public class PromotionService {

	private final PromotionReader promotionReader;
	private final PromotionWriter promotionWriter;
	private final CouponReader couponReader;

	@Transactional
	public Long createPromotion(NewPromotion newPromotion) {
		Promotion promotion = Promotion.of(newPromotion, promotionReader.readNextDisplayOrder());
		promotion.validateConfiguration();
		return promotionWriter.create(promotion);
	}

	@Transactional(readOnly = true)
	public List<PromotionItem> getPromotions() {
		return promotionReader.readAll().stream().map(PromotionItem::from).toList();
	}

	@Transactional(readOnly = true)
	public PromotionDetail getPromotion(Long promotionId) {
		return toDetail(promotionReader.read(promotionId));
	}

	/**
	 * 이벤트 행을 잠근 뒤 읽은 값에 합쳐, 동시에 온 수정이 서로의 변경을 지우지 않음
	 * 회차도 이 잠금을 잡고 만들므로 기간을 확인하는 사이에 새 회차가 생기지 않음
	 */
	@Transactional
	public PromotionDetail updatePromotion(Long promotionId, PromotionPatch patch) {
		Promotion promotion = promotionReader.readForUpdate(promotionId);
		promotion.update(patch);
		promotion.validateConfiguration();
		if (couponReader.existsOutsidePeriod(promotionId, promotion.getStartDate(), promotion.getEndDate())) {
			throw new CoreException(ErrorType.PROMOTION_PERIOD_EXCLUDES_COUPON);
		}
		return toDetail(promotion);
	}

	private PromotionDetail toDetail(Promotion promotion) {
		LocalDate earliest = promotion
			.findEarliestDateToCreate(CouponTime.toKoreanTime(couponReader.readDatabaseNow()));
		LocalDate appliesFrom = couponReader.readFirstDateWithoutCoupon(promotion.getId(), earliest);
		return new PromotionDetail(PromotionItem.from(promotion),
			promotion.isOpenOn(appliesFrom) ? appliesFrom : null);
	}
}
