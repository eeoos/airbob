package kr.kro.airbob.core.domain.coupon.daily;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.CouponWriter;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertRequest;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 오늘의 이벤트 캠페인을 여는 확인의 각 단계, 오늘은 DB 시각의 한국 날짜
 * 단계마다 따로 커밋해, 도중에 실패하거나 앱이 죽어도 다음 확인이 이어서 함
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DailyCouponEventService {

	private static final Duration ALERT_LEAD_TIME = Duration.ofHours(1);

	private final DailyCouponPolicyReader policyReader;
	private final CouponReader couponReader;
	private final CouponWriter couponWriter;
	private final OperatorAlertOutboxPublisher alertPublisher;

	/**
	 * 이벤트가 켜져 있고 오늘의 캠페인이 없으며 기본값의 발급 시작 전이면 기본값으로 만듦
	 * 기본값 행을 먼저 잠가, 끄기가 끝난 뒤에는 만들지 않고 먼저 커밋한 앱의 캠페인을 조회에서 봄
	 */
	@Transactional
	public void createTodayCampaign() {
		DailyCouponPolicy policy = policyReader.readForUpdate();
		LocalDateTime koreanNow = CouponTime.toKoreanTime(couponReader.readDatabaseNow());
		LocalDate today = koreanNow.toLocalDate();
		if (!policy.isEnabled() || !policy.resolveEarliestEventDate(koreanNow).equals(today)
			|| couponReader.findEventCampaign(today).isPresent()) {
			return;
		}
		Coupon coupon = Coupon.of(policy.toNewCoupon(today));
		coupon.validateConfiguration();
		Long couponId = couponWriter.create(coupon);
		// 저장하는 사이 발급이 시작된 캠페인은 준비도 삭제도 할 수 없어 그 이벤트 날짜를 막으므로 되돌림
		if (!couponReader.readDatabaseNow().isBefore(coupon.getIssueStartAt())) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
		log.info("Daily coupon campaign created. eventDate={}, couponId={}", today, couponId);
	}

	/** 오늘의 캠페인이 활성이고 재고를 준비하지 않았으며 발급 시작 전이면 그 ID, 이벤트의 켜짐 여부는 보지 않음 */
	@Transactional(readOnly = true)
	public Optional<Long> getCouponIdToPrepare() {
		LocalDateTime now = couponReader.readDatabaseNow();
		return couponReader.findEventCampaign(toKoreanDate(now))
			.filter(coupon -> coupon.awaitsStockPreparation() && now.isBefore(coupon.getIssueStartAt()))
			.map(Coupon::getId);
	}

	/**
	 * 발급 시작 1시간 전부터 시작 전 사이인데 오늘의 이벤트를 열 수 없으면 운영자 알림을 남김
	 * 앞 단계가 실패한 뒤 부르며, 그사이 준비를 마쳤을 수 있어 다시 읽고 판단
	 */
	@Transactional
	public void alertIfNotPrepared() {
		LocalDateTime now = couponReader.readDatabaseNow();
		LocalDate today = toKoreanDate(now);
		boolean alertNeeded = findUnpreparedIssueStart(today)
			.filter(issueStartAt -> !now.isBefore(issueStartAt.minus(ALERT_LEAD_TIME)) && now.isBefore(issueStartAt))
			.isPresent();
		if (alertNeeded) {
			alertPublisher.append(OperatorAlertRequest.dailyCouponNotPrepared(today));
		}
	}

	/** 준비를 마치지 못한 오늘 이벤트의 발급 시작(UTC), 준비됐거나 비활성이거나 캠페인 없이 꺼져 있으면 빈 값 */
	private Optional<LocalDateTime> findUnpreparedIssueStart(LocalDate today) {
		Optional<Coupon> campaign = couponReader.findEventCampaign(today);
		if (campaign.isPresent()) {
			return campaign.filter(Coupon::awaitsStockPreparation).map(Coupon::getIssueStartAt);
		}
		return Optional.of(policyReader.read()).filter(DailyCouponPolicy::isEnabled)
			.map(policy -> CouponTime.toUtc(CouponTime.fromKoreanTime(today.atTime(policy.getIssueStartTime()))));
	}

	private static LocalDate toKoreanDate(LocalDateTime utc) {
		return CouponTime.toKoreanTime(utc).toLocalDate();
	}
}
