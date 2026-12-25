package kr.kro.airbob.core.domain.coupon.daily;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.NewCoupon;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/**
 * 매일 여는 이벤트의 켜짐 여부와 캠페인을 만들 때 쓰는 기본값
 * 마이그레이션이 넣은 한 행만 있고, 앱은 고치기만 함
 */
@Entity
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DailyCouponPolicy extends BaseEntity {

	public static final Long ID = 1L;

	// 캠페인 이름의 앞에 붙는 날짜("12월 31일 ", 최대 8자)까지 캠페인 이름에 들어가는 길이
	public static final int NAME_MAX_LENGTH = Coupon.TEXT_MAX_LENGTH - 8;

	private static final LocalTime LAST_SECOND_OF_DAY = LocalTime.of(23, 59, 59);

	@Id
	private Long id;

	private boolean enabled;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private DiscountType discountType;

	@Column(nullable = false)
	private Integer discountValue;

	@Column(nullable = false)
	private Integer maxDiscountAmount;

	@Column(nullable = false)
	private Integer minPaymentPrice;

	@Column(nullable = false)
	private Integer totalQuantity;

	// 한국 시각, 다른 쿠폰 시각과 달리 UTC로 바꾸지 않음
	// 기본 매핑은 JVM 시간대와 hibernate.jdbc.time_zone(UTC)의 차이만큼 옮겨 읽으므로 LocalTime을 드라이버와 직접 주고받음
	@JdbcTypeCode(SqlTypes.LOCAL_TIME)
	@Column(nullable = false)
	private LocalTime issueStartTime;

	@JdbcTypeCode(SqlTypes.LOCAL_TIME)
	@Column(nullable = false)
	private LocalTime issueEndTime;

	public void update(DailyCouponPolicyPatch patch) {
		if (patch.enabled() != null)
			this.enabled = patch.enabled();
		if (patch.name() != null)
			this.name = patch.name();
		if (patch.discountType() != null)
			this.discountType = patch.discountType();
		if (patch.discountValue() != null)
			this.discountValue = patch.discountValue();
		if (patch.maxDiscountAmount() != null)
			this.maxDiscountAmount = patch.maxDiscountAmount();
		if (patch.minPaymentPrice() != null)
			this.minPaymentPrice = patch.minPaymentPrice();
		if (patch.totalQuantity() != null)
			this.totalQuantity = patch.totalQuantity();
		if (patch.issueStartTime() != null)
			this.issueStartTime = patch.issueStartTime();
		if (patch.issueEndTime() != null)
			this.issueEndTime = patch.issueEndTime();
	}

	/**
	 * 이 값으로 만든 캠페인이 그날 열릴 수 있는지 검사
	 * 발급 시각의 열은 초 단위로 반올림해 23:59:59.9가 읽을 수 없는 24:00:00이 되므로 소수 초도 거절
	 */
	public void validateConfiguration() {
		if (name.isBlank() || name.length() > NAME_MAX_LENGTH
			|| discountValue < 1 || (discountType == DiscountType.PERCENTAGE && discountValue > 100)
			|| maxDiscountAmount < 1 || minPaymentPrice < 0 || totalQuantity < 1
			|| issueStartTime.getNano() != 0 || issueEndTime.getNano() != 0
			|| issueStartTime.isBefore(Coupon.EARLIEST_EVENT_ISSUE_START) || !issueStartTime.isBefore(issueEndTime)) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
	}

	/** 그날의 이벤트 캠페인, 발급 시각과 관계없이 그날의 마지막 초까지 사용 */
	public NewCoupon toNewCoupon(LocalDate eventDate) {
		Instant issueStartAt = CouponTime.fromKoreanTime(eventDate.atTime(issueStartTime));
		return new NewCoupon(
			"%d월 %d일 %s".formatted(eventDate.getMonthValue(), eventDate.getDayOfMonth(), name),
			null,
			discountType,
			discountValue,
			minPaymentPrice,
			maxDiscountAmount,
			issueStartAt,
			CouponTime.fromKoreanTime(eventDate.atTime(issueEndTime)),
			issueStartAt,
			CouponTime.fromKoreanTime(eventDate.atTime(LAST_SECOND_OF_DAY)),
			true,
			totalQuantity,
			eventDate);
	}

	/** 이 값으로 캠페인을 만들 수 있는 가장 이른 날짜, 오늘의 발급 시작이 지났으면 내일 */
	public LocalDate resolveEarliestEventDate(LocalDateTime koreanNow) {
		LocalDate today = koreanNow.toLocalDate();
		return koreanNow.toLocalTime().isBefore(issueStartTime) ? today : today.plusDays(1);
	}
}
