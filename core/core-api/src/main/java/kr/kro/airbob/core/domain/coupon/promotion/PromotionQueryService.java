package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import lombok.RequiredArgsConstructor;

/** 회원과 비회원의 이벤트 조회, 쿠폰 전용 Redis가 멈춰도 답하도록 MySQL만 읽음 */
@Service
@RequiredArgsConstructor
public class PromotionQueryService {

	private final PromotionReader promotionReader;
	private final CouponReader couponReader;

	/** 켜져 있고 종료일이 지나지 않은 이벤트, 시작일 전인 이벤트 포함 */
	@Transactional(readOnly = true)
	public List<PublicPromotion> getPromotions() {
		LocalDate today = CouponTime.toKoreanTime(couponReader.readDatabaseNow()).toLocalDate();
		return promotionReader.readActiveNotEndedOn(today).stream().map(PublicPromotion::from).toList();
	}

	/** 켜진 이벤트와 오늘 회차, 종료일이 지난 이벤트 포함 */
	@Transactional(readOnly = true)
	public PublicPromotionDetail getPromotion(Long promotionId) {
		LocalDateTime readAt = couponReader.readDatabaseNow();
		long readTick = System.nanoTime();
		LocalDate today = CouponTime.toKoreanTime(readAt).toLocalDate();
		Promotion promotion = promotionReader.readActive(promotionId);
		List<Coupon> coupons = couponReader.readPromotionCouponsFrom(promotionId, today);
		Map<Long, Integer> savedCounts = couponReader.countSavedByCouponId(
			coupons.stream().map(Coupon::getId).toList());
		return new PromotionDetailSnapshot(promotion, coupons, savedCounts, readAt, readTick).toDetail(readTick);
	}
}
