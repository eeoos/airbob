package kr.kro.airbob.core.domain.coupon.daily;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class DailyCouponQueryService {

	/** 한 번에 조회하는 이벤트 날짜의 수, 시작과 끝 날짜 포함 */
	public static final int MAX_PERIOD_DAYS = 31;

	private final CouponReader couponReader;

	/** from이 null이면 오늘의 한국 날짜부터, to가 null이면 최대 기간까지 */
	@Transactional(readOnly = true)
	public List<DailyCoupon> getDailyCoupons(LocalDate from, LocalDate to) {
		LocalDate start = from != null ? from
			: CouponTime.toKoreanTime(couponReader.readDatabaseNow()).toLocalDate();
		LocalDate end = to != null ? to : start.plusDays(MAX_PERIOD_DAYS - 1);
		return couponReader.readEventCampaigns(start, end).stream().map(DailyCoupon::from).toList();
	}
}
