package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Objects;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.CouponTime;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.persistence.BaseEntity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

/** 쿠폰 이벤트의 화면 정보, 기간, 켜짐 여부와 날마다 여는 회차의 기본값 */
@Entity
@Getter
@SuperBuilder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Promotion extends BaseEntity {

	public static final int DESCRIPTION_MAX_LENGTH = 1000;
	public static final int MAX_USABLE_DAYS = 365;

	/** 끝을 정하지 않는 상시 이벤트의 종료일 */
	public static final LocalDate PERPETUAL_END_DATE = CouponTime.MAX_DATABASE_DATE;

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private String name;

	@Column(nullable = false)
	private String couponName;

	private String description;

	private String imageUrl;

	// 시작일과 종료일 모두 이벤트를 여는 한국 날짜
	@Column(nullable = false)
	private LocalDate startDate;

	@Column(nullable = false)
	private LocalDate endDate;

	private boolean isActive;

	// 작은 값이 먼저, 같으면 나중에 만든 이벤트가 먼저
	@Column(nullable = false)
	private Integer displayOrder;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private DiscountType discountType;

	@Column(nullable = false)
	private Integer discountValue;

	// 정률 할인의 상한, null이면 상한 없음
	private Integer maxDiscountAmount;

	// 할인 전 숙박 금액의 하한, null이면 하한 없음
	private Integer minPaymentPrice;

	@Column(nullable = false)
	private Integer totalQuantity;

	// 한국 시각, 회차의 시각과 달리 UTC로 바꾸지 않음
	// 기본 매핑은 JVM 시간대와 hibernate.jdbc.time_zone(UTC)의 차이만큼 옮겨 읽으므로 LocalTime을 드라이버와 직접 주고받음
	@JdbcTypeCode(SqlTypes.LOCAL_TIME)
	@Column(nullable = false)
	private LocalTime issueStartTime;

	@JdbcTypeCode(SqlTypes.LOCAL_TIME)
	@Column(nullable = false)
	private LocalTime issueEndTime;

	// 받은 날을 포함해 쿠폰을 쓸 수 있는 날수
	@Column(nullable = false)
	private Integer usableDays;

	/** 꺼진 이벤트, 종료일이 없으면 상시 이벤트이고 노출 순서가 없으면 다음 순서 */
	public static Promotion of(NewPromotion promotion, int nextDisplayOrder) {
		return Promotion.builder()
			.name(promotion.name())
			.couponName(promotion.couponName())
			.description(promotion.description())
			.startDate(promotion.startDate())
			.endDate(Objects.requireNonNullElse(promotion.endDate(), PERPETUAL_END_DATE))
			.isActive(false)
			.displayOrder(Objects.requireNonNullElse(promotion.displayOrder(), nextDisplayOrder))
			.discountType(promotion.discountType())
			.discountValue(promotion.discountValue())
			.maxDiscountAmount(promotion.maxDiscountAmount())
			.minPaymentPrice(promotion.minPaymentPrice())
			.totalQuantity(promotion.totalQuantity())
			.issueStartTime(promotion.issueStartTime())
			.issueEndTime(promotion.issueEndTime())
			.usableDays(promotion.usableDays())
			.build();
	}

	/** 이미지가 없는 이벤트는 켤 수 없음 */
	public void update(PromotionPatch patch) {
		if (patch.name() != null)
			this.name = patch.name();
		if (patch.couponName() != null)
			this.couponName = patch.couponName();
		if (patch.description() != null)
			this.description = patch.description();
		if (patch.startDate() != null)
			this.startDate = patch.startDate();
		if (patch.endDate() != null)
			this.endDate = patch.endDate();
		if (patch.isActive() != null)
			this.isActive = patch.isActive();
		if (patch.displayOrder() != null)
			this.displayOrder = patch.displayOrder();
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
		if (patch.usableDays() != null)
			this.usableDays = patch.usableDays();
		if (isActive && imageUrl == null)
			throw new CoreException(ErrorType.PROMOTION_IMAGE_REQUIRED);
	}

	/** 새 이미지로 바꾸고 더 쓰지 않는 앞 이미지의 주소 반환, 처음 올리는 이미지면 null */
	public String replaceImage(String newImageUrl) {
		String replacedImageUrl = imageUrl;
		this.imageUrl = newImageUrl;
		return replacedImageUrl;
	}

	/**
	 * 이 값으로 회차를 열 수 있는지 검사
	 * 발급 시각의 열은 초 단위로 반올림해 23:59:59.9가 읽을 수 없는 24:00:00이 되므로 소수 초도 거절
	 */
	public void validateConfiguration() {
		if (isInvalidName(name) || isInvalidName(couponName)
			|| (description != null && description.length() > DESCRIPTION_MAX_LENGTH)
			|| startDate.isBefore(CouponTime.MIN_DATABASE_DATE) || endDate.isAfter(CouponTime.MAX_DATABASE_DATE)
			|| endDate.isBefore(startDate) || displayOrder < 0
			|| discountValue < 1 || (discountType == DiscountType.PERCENTAGE && discountValue > 100)
			|| (maxDiscountAmount != null && maxDiscountAmount < 1)
			|| (minPaymentPrice != null && minPaymentPrice < 0)
			|| totalQuantity < 1 || usableDays < 1 || usableDays > MAX_USABLE_DAYS
			|| issueStartTime.getNano() != 0 || issueEndTime.getNano() != 0
			|| issueStartTime.isBefore(Coupon.EARLIEST_EVENT_ISSUE_START) || !issueStartTime.isBefore(issueEndTime)) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
	}

	private static boolean isInvalidName(String value) {
		return value.isBlank() || value.length() > Coupon.TEXT_MAX_LENGTH;
	}
}
