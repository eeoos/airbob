package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import lombok.RequiredArgsConstructor;

/** 관리자의 회차 미리 만들기와 조회 */
@Service
@RequiredArgsConstructor
public class PromotionCouponService {

	/** 한 번에 조회하는 이벤트 날짜의 수, 시작과 끝 날짜 포함 */
	public static final int MAX_PERIOD_DAYS = 31;

	private final PromotionReader promotionReader;
	private final CouponReader couponReader;
	private final PromotionCouponWriter promotionCouponWriter;

	/** 이벤트 행을 잠가, 이벤트 값의 수정이나 앱의 자동 만들기와 겹쳐도 차례로 처리 */
	@Transactional
	public Long createCoupon(Long promotionId, NewPromotionCoupon newCoupon) {
		return promotionCouponWriter.create(promotionReader.readForUpdate(promotionId), newCoupon);
	}

	/** from이 null이면 오늘의 한국 날짜부터, to가 null이면 최대 기간까지 */
	@Transactional(readOnly = true)
	public List<PromotionCoupon> getCoupons(Long promotionId, LocalDate from, LocalDate to) {
		promotionReader.read(promotionId);
		LocalDate start = from != null ? from
			: CouponTime.toKoreanTime(couponReader.readDatabaseNow()).toLocalDate();
		LocalDate end = to != null ? to : start.plusDays(MAX_PERIOD_DAYS - 1);
		List<Coupon> coupons = couponReader.readPromotionCoupons(promotionId, start, end);
		Map<Long, Integer> savedCounts = couponReader.countSavedByCouponId(
			coupons.stream().map(Coupon::getId).toList());
		return coupons.stream().map(coupon -> PromotionCoupon.of(coupon, savedCounts.get(coupon.getId()))).toList();
	}
}
