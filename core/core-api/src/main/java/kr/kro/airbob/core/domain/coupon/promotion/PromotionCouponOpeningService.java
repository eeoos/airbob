package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponReader;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 켜진 이벤트의 오늘 회차를 여는 확인의 각 단계, 오늘은 DB 시각의 한국 날짜
 * 이벤트와 단계마다 따로 커밋해, 도중에 실패하거나 앱이 죽어도 다음 확인이 이어서 함
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromotionCouponOpeningService {

	private static final Duration ALERT_LEAD_TIME = Duration.ofHours(1);

	private final PromotionReader promotionReader;
	private final CouponReader couponReader;
	private final PromotionCouponWriter promotionCouponWriter;
	private final OperatorAlertOutboxPublisher alertPublisher;

	/** 켜져 있고 오늘이 기간 안인 이벤트 */
	@Transactional(readOnly = true)
	public List<Long> getPromotionIdsToOpen() {
		return promotionReader.readActiveIdsOpenOn(toKoreanDate(couponReader.readDatabaseNow()));
	}

	/**
	 * 이벤트가 켜져 있고 오늘이 기간 안인데 오늘 회차가 없으며 이벤트의 발급 시작 전이면 이벤트 값으로 만듦
	 * 이벤트 행을 먼저 잠가, 끄기가 끝난 뒤에는 만들지 않고 먼저 커밋한 앱이나 관리자의 회차를 조회에서 봄
	 */
	@Transactional
	public void createTodayCoupon(Long promotionId) {
		Promotion promotion = promotionReader.readForUpdate(promotionId);
		LocalDateTime koreanNow = CouponTime.toKoreanTime(couponReader.readDatabaseNow());
		LocalDate today = koreanNow.toLocalDate();
		if (!promotion.isActive() || !promotion.isOpenOn(today) || !promotion.isBeforeIssueStart(koreanNow)
			|| couponReader.findPromotionCoupon(promotionId, today).isPresent()) {
			return;
		}
		Long couponId = promotionCouponWriter.create(promotion, NewPromotionCoupon.from(today));
		log.info("Promotion coupon created. promotionId={}, eventDate={}, couponId={}", promotionId, today, couponId);
	}

	/** 오늘 회차가 활성이고 재고를 준비하지 않았으며 발급 시작 전이면 그 ID */
	@Transactional(readOnly = true)
	public Optional<Long> getCouponIdToPrepare(Long promotionId) {
		LocalDateTime now = couponReader.readDatabaseNow();
		return couponReader.findPromotionCoupon(promotionId, toKoreanDate(now))
			.filter(coupon -> coupon.awaitsStockPreparation() && now.isBefore(coupon.getIssueStartAt()))
			.map(Coupon::getId);
	}

	/**
	 * 발급 시작 1시간 전부터 시작 전 사이인데 켜진 이벤트의 오늘 회차를 열 수 없으면 운영자 알림을 남김
	 * 앞 단계가 실패한 뒤 부르며, 그사이 준비를 마쳤거나 이벤트를 껐을 수 있어 다시 읽고 판단
	 */
	@Transactional
	public void alertIfNotPrepared(Long promotionId) {
		LocalDateTime now = couponReader.readDatabaseNow();
		LocalDate today = toKoreanDate(now);
		boolean alertNeeded = findUnpreparedIssueStart(promotionReader.read(promotionId), today)
			.filter(issueStartAt -> !now.isBefore(issueStartAt.minus(ALERT_LEAD_TIME)) && now.isBefore(issueStartAt))
			.isPresent();
		if (alertNeeded) {
			alertPublisher.append(OperatorAlertRequest.dailyCouponNotPrepared(promotionId, today));
		}
	}

	/** 준비를 마치지 못한 오늘 회차의 발급 시작(UTC), 준비됐거나 오늘 열지 않는 이벤트면 빈 값 */
	private Optional<LocalDateTime> findUnpreparedIssueStart(Promotion promotion, LocalDate today) {
		if (!promotion.isActive() || !promotion.isOpenOn(today)) {
			return Optional.empty();
		}
		Optional<Coupon> coupon = couponReader.findPromotionCoupon(promotion.getId(), today);
		if (coupon.isPresent()) {
			return coupon.filter(Coupon::awaitsStockPreparation).map(Coupon::getIssueStartAt);
		}
		return Optional.of(CouponTime.toUtc(CouponTime.fromKoreanTime(today.atTime(promotion.getIssueStartTime()))));
	}

	private static LocalDate toKoreanDate(LocalDateTime utc) {
		return CouponTime.toKoreanTime(utc).toLocalDate();
	}
}
