package kr.kro.airbob.core.domain.coupon;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

@Entity
@Getter
@SuperBuilder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Coupon extends BaseEntity {

	public static final int TEXT_MAX_LENGTH = 255;

	// 회차가 발급을 시작할 수 있는 가장 이른 한국 시각
	// 앱이 그날 0시부터 재고를 준비할 시간
	public static final LocalTime EARLIEST_EVENT_ISSUE_START = LocalTime.of(1, 0);

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	// 이 회차를 여는 이벤트, 만든 뒤에는 바꾸지 않음
	@Column(nullable = false)
	private Long promotionId;

	// 회차를 여는 한국 날짜, 한 이벤트의 한 날짜에 하나뿐이고 만든 뒤에는 바꾸지 않음
	@Column(nullable = false)
	private LocalDate eventDate;

	@Column(nullable = false)
	private String name;

	private String description;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private DiscountType discountType;

	// PERCENTAGE면 할인율(%), FIXED_AMOUNT면 할인 금액(원)
	@Column(nullable = false)
	private Integer discountValue;

	// 최소 결제 금액(미만이면 적용 불가)
	private Integer minPaymentPrice;

	// 정률 할인 시 최대 할인 금액 상한
	private Integer maxDiscountAmount;

	// 업무 시각은 UTC로 저장·비교
	// API는 UTC 시각(Instant)을 내보내고 화면 표시는 프론트엔드가 맡음
	@Column(nullable = false)
	private LocalDateTime issueStartAt;

	@Column(nullable = false)
	private LocalDateTime issueEndAt;

	@Column(nullable = false)
	private LocalDateTime usableFrom;

	@Column(nullable = false)
	private LocalDateTime usableUntil;

	@Column(nullable = false)
	private Boolean isActive;

	// 신규 생성은 양수만 허용, 과거 NULL 데이터를 이관하기 전까지 DB는 NULL 허용
	private Integer totalQuantity;

	private LocalDateTime stockPreparedAt;

	public static Coupon of(NewCoupon dto) {
		validateQuantity(dto.totalQuantity());
		return Coupon.builder()
			.promotionId(dto.promotionId())
			.eventDate(dto.eventDate())
			.name(dto.name())
			.discountType(dto.discountType())
			.discountValue(dto.discountValue())
			.minPaymentPrice(dto.minPaymentPrice())
			.maxDiscountAmount(dto.maxDiscountAmount())
			.issueStartAt(CouponTime.toUtc(dto.issueStartAt()))
			.issueEndAt(CouponTime.toUtc(dto.issueEndAt()))
			.usableFrom(CouponTime.toUtc(dto.usableFrom()))
			.usableUntil(CouponTime.toUtc(dto.usableUntil()))
			.isActive(dto.isActive())
			.totalQuantity(dto.totalQuantity())
			.build();
	}

	public void update(CouponPatch dto) {
		if (dto.name() != null)
			this.name = dto.name();
		if (dto.description() != null)
			this.description = dto.description();
		if (dto.discountType() != null)
			this.discountType = dto.discountType();
		if (dto.discountValue() != null)
			this.discountValue = dto.discountValue();
		if (dto.minPaymentPrice() != null)
			this.minPaymentPrice = dto.minPaymentPrice();
		if (dto.maxDiscountAmount() != null)
			this.maxDiscountAmount = dto.maxDiscountAmount();
		if (dto.issueStartAt() != null)
			this.issueStartAt = CouponTime.toUtc(dto.issueStartAt());
		if (dto.issueEndAt() != null)
			this.issueEndAt = CouponTime.toUtc(dto.issueEndAt());
		if (dto.usableFrom() != null)
			this.usableFrom = CouponTime.toUtc(dto.usableFrom());
		if (dto.usableUntil() != null)
			this.usableUntil = CouponTime.toUtc(dto.usableUntil());
		if (dto.isActive() != null)
			this.isActive = dto.isActive();
		if (dto.totalQuantity() != null)
			this.totalQuantity = dto.totalQuantity();
	}

	// 발급이 시작된 뒤에도 받는 수정인지 판정
	// 발급 설정은 발급 종료를 앞당기는 것만, 할인 조건과 사용 기간은 회원에게 유리한 쪽만 허용
	// 보내지 않은 값과 기존과 같은 값은 변경이 아님
	public boolean canUpdateAfterIssuanceStart(CouponPatch dto) {
		return !changesLockedIssuance(dto) && !worsensForMembers(dto);
	}

	public boolean changesIssueStart(CouponPatch dto) {
		return differs(CouponTime.toUtc(dto.issueStartAt()), issueStartAt);
	}

	public boolean movesIssueEndEarlier(CouponPatch dto) {
		return isEarlier(dto.issueEndAt(), issueEndAt);
	}

	public void markStockPrepared(LocalDateTime preparedAt) {
		if (preparedAt == null) {
			throw new IllegalArgumentException("재고 준비 시각은 필수입니다.");
		}
		if (stockPreparedAt != null) {
			throw new IllegalStateException("재고 준비 이력은 덮어쓸 수 없습니다.");
		}
		this.stockPreparedAt = preparedAt;
	}

	public boolean isStockPrepared() {
		return stockPreparedAt != null;
	}

	// 발급하려면 재고를 준비해야 하는 캠페인(활성, 재고 준비 안 됨)
	public boolean awaitsStockPreparation() {
		return Boolean.TRUE.equals(isActive) && !isStockPrepared();
	}

	public void changeTotalQuantity(Integer quantity) {
		validateQuantity(quantity);
		this.totalQuantity = quantity;
	}

	public static void validateQuantity(Integer quantity) {
		if (quantity == null || quantity < 1) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
	}

	public void validateConfiguration() {
		validateQuantity(totalQuantity);
		if (name == null || name.isBlank() || exceedsTextLimit(name) || exceedsTextLimit(description)
			|| discountType == null || discountValue == null
			|| discountValue <= 0 || (discountType == DiscountType.PERCENTAGE && discountValue > 100)
			|| (minPaymentPrice != null && minPaymentPrice < 0)
			|| (maxDiscountAmount != null && maxDiscountAmount < 0)
			|| isActive == null || issueStartAt == null || issueEndAt == null
			|| !issueEndAt.isAfter(issueStartAt) || usableFrom == null || usableUntil == null
			|| !usableUntil.isAfter(usableFrom) || usableUntil.isBefore(issueEndAt)
			|| !isIssuedWithinEventDate()) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
	}

	public void scheduleIssuance(LocalDateTime start, LocalDateTime end) {
		if (start == null || end == null || !end.isAfter(start)) {
			throw new IllegalArgumentException("유효한 발급 기간이 필요합니다.");
		}
		this.issueStartAt = start;
		this.issueEndAt = end;
	}

	// 쿠폰 전용 Redis에 발급 기록이 있어야 하는 캠페인(활성, 재고 준비됨, 종료 전)
	// 이벤트를 다시 켜면 이어서 발급하므로 꺼진 이벤트의 캠페인도 해당, 회원에게 보이려면 이벤트도 켜져 있어야 함
	public boolean needsIssuanceRecordAt(LocalDateTime now) {
		return isIssuancePrepared() && now.isBefore(issueEndAt);
	}

	// 쿠폰 전용 Redis에 발급 정보를 두는 캠페인(활성, 재고 준비됨)
	public boolean isIssuancePrepared() {
		return Boolean.TRUE.equals(isActive) && isStockPrepared();
	}

	public boolean isIssueOpen(LocalDateTime now) {
		return !now.isBefore(issueStartAt) && now.isBefore(issueEndAt);
	}

	// 발급된 쿠폰을 사용할 수 있는지 (활성·기간만 확인, 재고는 무관)
	public boolean isUsable(LocalDateTime now) {
		return Boolean.TRUE.equals(isActive)
			&& !now.isBefore(usableFrom)
			&& now.isBefore(usableUntil);
	}

	/**
	 * 결제(원가) 금액에 대한 할인액, 원가를 넘지 않음
	 *  - 최소 결제 금액 미달 시 0
	 *  - PERCENTAGE: 비율 적용 후 maxDiscountAmount 상한
	 *  - FIXED_AMOUNT: 정액
	 */
	public long calculateDiscount(long amount) {
		if (minPaymentPrice != null && amount < minPaymentPrice) {
			return 0L;
		}

		long discount;
		if (discountType == DiscountType.PERCENTAGE) {
			discount = amount * discountValue / 100;
			if (maxDiscountAmount != null && discount > maxDiscountAmount) {
				discount = maxDiscountAmount;
			}
		} else {
			discount = discountValue;
		}
		return Math.min(discount, amount);
	}

	// 발급 종료가 발급 시작보다 뒤인 것은 validateConfiguration이 먼저 확인
	private boolean isIssuedWithinEventDate() {
		LocalDateTime koreanStart = CouponTime.toKoreanTime(issueStartAt);
		return koreanStart.toLocalDate().equals(eventDate)
			&& !koreanStart.toLocalTime().isBefore(EARLIEST_EVENT_ISSUE_START)
			&& CouponTime.toKoreanTime(issueEndAt).toLocalDate().equals(eventDate);
	}

	private static boolean exceedsTextLimit(String value) {
		return value != null && value.length() > TEXT_MAX_LENGTH;
	}

	private boolean changesLockedIssuance(CouponPatch dto) {
		return changesIssueStart(dto)
			|| isLater(dto.issueEndAt(), issueEndAt)
			|| differs(dto.isActive(), isActive)
			|| differs(dto.totalQuantity(), totalQuantity);
	}

	// 상한이 없던 쿠폰에 최대 할인액을 두는 것도 불리한 변경, 최소 결제 금액이 없으면 0과 같음
	private boolean worsensForMembers(CouponPatch dto) {
		return differs(dto.discountType(), discountType)
			|| (dto.discountValue() != null && dto.discountValue() < discountValue)
			|| (dto.maxDiscountAmount() != null
				&& (maxDiscountAmount == null || dto.maxDiscountAmount() < maxDiscountAmount))
			|| (dto.minPaymentPrice() != null
				&& dto.minPaymentPrice() > Objects.requireNonNullElse(minPaymentPrice, 0))
			|| isLater(dto.usableFrom(), usableFrom)
			|| isEarlier(dto.usableUntil(), usableUntil);
	}

	private boolean isLater(Instant requested, LocalDateTime current) {
		return requested != null && CouponTime.toUtc(requested).isAfter(current);
	}

	private boolean isEarlier(Instant requested, LocalDateTime current) {
		return requested != null && CouponTime.toUtc(requested).isBefore(current);
	}

	private boolean differs(Object requested, Object current) {
		return requested != null && !requested.equals(current);
	}
}
