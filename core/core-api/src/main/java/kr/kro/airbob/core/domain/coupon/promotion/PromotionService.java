package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.core.domain.coupon.CouponCampaignChanger;
import kr.kro.airbob.core.domain.coupon.CouponCampaignSynchronizer;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.image.S3ImageUploader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 관리자의 이벤트 만들기, 조회, 수정, 삭제 */
@Service
@RequiredArgsConstructor
public class PromotionService {

	private final PromotionReader promotionReader;
	private final PromotionWriter promotionWriter;
	private final CouponReader couponReader;
	private final CouponCampaignChanger campaignChanger;
	private final CouponCampaignSynchronizer campaignSynchronizer;
	private final S3ImageUploader s3ImageUploader;
	private final PlatformTransactionManager transactionManager;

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
	 * 켜거나 끄면 회차의 발급을 닫은 채 저장하고, 커밋된 뒤 저장된 상태에 맞춰 다시 열어 끄기가 성공한 뒤에는 발급하지 않음
	 * 닫은 뒤 저장하지 못하면 닫힌 채 남아 주기 작업이 저장된 상태로 맞춤
	 */
	public PromotionDetail updatePromotion(Long promotionId, PromotionPatch patch) {
		List<Long> closedCouponIds = new ArrayList<>();
		PromotionDetail detail = new TransactionTemplate(transactionManager).execute(status -> {
			Promotion promotion = promotionReader.readForUpdate(promotionId);
			boolean wasActive = promotion.isActive();
			PromotionDetail updated = update(promotion, patch);
			// 거절되는 수정이 발급을 멈추지 않도록 다른 검사를 모두 마친 뒤 닫음
			if (promotion.isActive() != wasActive) {
				closedCouponIds.addAll(campaignChanger.closePromotion(promotionId));
			}
			return updated;
		});
		closedCouponIds.forEach(campaignSynchronizer::synchronizeAfterChange);
		return detail;
	}

	/**
	 * 꺼져 있고 회차가 없는 이벤트를 지움, 켜져 있으면 회차보다 먼저 거절
	 * 이벤트 행을 먼저 잠가, 겹친 수정이나 회차 만들기, 이미지 업로드가 끝난 뒤의 상태로 판단
	 * 기다리는 사이 커밋된 회차를 놓치지 않도록, 잠금을 얻기 전에 잠그지 않는 조회를 하지 않음
	 * 이미지 파일은 삭제가 커밋된 뒤 지움(실패는 기록만), 커밋이 실패하거나 결과를 모르면 파일을 남김
	 */
	public void deletePromotion(Long promotionId) {
		String imageUrl = new TransactionTemplate(transactionManager).execute(status -> {
			Promotion promotion = promotionReader.readForUpdate(promotionId);
			if (promotion.isActive()) {
				throw new CoreException(ErrorType.PROMOTION_STILL_ACTIVE);
			}
			if (couponReader.existsByPromotionId(promotionId)) {
				throw new CoreException(ErrorType.PROMOTION_HAS_COUPON);
			}
			promotionWriter.delete(promotion);
			return promotion.getImageUrl();
		});
		if (imageUrl != null) {
			s3ImageUploader.delete(imageUrl);
		}
	}

	private PromotionDetail update(Promotion promotion, PromotionPatch patch) {
		promotion.update(patch);
		promotion.validateConfiguration();
		if (couponReader.existsOutsidePeriod(promotion.getId(), promotion.getStartDate(), promotion.getEndDate())) {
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
