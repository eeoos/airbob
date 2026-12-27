package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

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
import kr.kro.airbob.core.domain.coupon.NewCoupon;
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

	private static final LocalTime LAST_SECOND_OF_DAY = LocalTime.of(23, 59, 59);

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

	/** 이 값으로 회차를 열 수 있는지 검사 */
	public void validateConfiguration() {
		if (isInvalidName(name) || isInvalidName(couponName)
			|| (description != null && description.length() > DESCRIPTION_MAX_LENGTH)
			|| startDate.isBefore(CouponTime.MIN_DATABASE_DATE) || endDate.isAfter(CouponTime.MAX_DATABASE_DATE)
			|| endDate.isBefore(startDate) || displayOrder < 0
			|| discountValue < 1 || (discountType == DiscountType.PERCENTAGE && discountValue > 100)
			|| (maxDiscountAmount != null && maxDiscountAmount < 1)
			|| (minPaymentPrice != null && minPaymentPrice < 0)
			|| totalQuantity < 1 || usableDays < 1 || usableDays > MAX_USABLE_DAYS
			|| isInvalidIssueTime(issueStartTime, issueEndTime)) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
	}

	/** 이벤트 기간의 날인지, 시작일과 종료일 포함 */
	public boolean isOpenOn(LocalDate date) {
		return !date.isBefore(startDate) && !date.isAfter(endDate);
	}

	/** 이벤트 값으로 만드는 그날 회차의 발급 시작이 아직 오지 않았는지 */
	public boolean isBeforeIssueStart(LocalDateTime koreanNow) {
		return koreanNow.toLocalTime().isBefore(issueStartTime);
	}

	/** 이벤트 값으로 만드는 그날 회차의 발급 시작(UTC) */
	public LocalDateTime calculateIssueStartAt(LocalDate date) {
		return CouponTime.toUtc(CouponTime.fromKoreanTime(date.atTime(issueStartTime)));
	}

	/**
	 * 그날부터(그날 포함) 가장 먼저 열릴 회차의 발급 시작(UTC), 기간 안에 열릴 회차가 없으면 빈 값
	 * 회차가 있는 날은 그 회차의 시각, 없는 날은 이벤트의 발급 시작이고 비활성 회차의 날과 발급 시작이 지난 날은 제외
	 * @param from 오늘이거나 그 뒤의 한국 날짜, 회차가 없는 첫날에서 끝나 기간이 길어도 회차 수만큼만 확인
	 * @param coupons 그날부터의 이 이벤트의 회차 모두
	 */
	public Optional<LocalDateTime> findNextIssueStart(LocalDate from, List<Coupon> coupons, LocalDateTime now) {
		Map<LocalDate, Coupon> couponsByDate = coupons.stream()
			.collect(Collectors.toMap(Coupon::getEventDate, Function.identity()));
		LocalDate first = from.isBefore(startDate) ? startDate : from;
		for (LocalDate date = first; isOpenOn(date); date = date.plusDays(1)) {
			Coupon coupon = couponsByDate.get(date);
			if (coupon != null && !coupon.getIsActive()) {
				continue;
			}
			LocalDateTime issueStartAt = coupon != null ? coupon.getIssueStartAt() : calculateIssueStartAt(date);
			if (now.isBefore(issueStartAt)) {
				return Optional.of(issueStartAt);
			}
		}
		return Optional.empty();
	}

	/** 이미 있는 회차와 종료일을 보지 않고, 이벤트 값으로 회차를 만들 수 있는 첫 날짜 */
	public LocalDate findEarliestDateToCreate(LocalDateTime koreanNow) {
		LocalDate today = koreanNow.toLocalDate();
		LocalDate earliest = isBeforeIssueStart(koreanNow) ? today : today.plusDays(1);
		return earliest.isBefore(startDate) ? startDate : earliest;
	}

	/**
	 * 그날의 회차, 정하지 않은 값은 이벤트 값
	 * 이벤트 날짜를 첫날로 세어 사용 일수의 마지막 날 23:59:59까지 사용
	 */
	public NewCoupon toNewCoupon(NewPromotionCoupon coupon) {
		LocalDate eventDate = coupon.eventDate();
		LocalTime startTime = Objects.requireNonNullElse(coupon.issueStartTime(), issueStartTime);
		LocalTime endTime = Objects.requireNonNullElse(coupon.issueEndTime(), issueEndTime);
		if (!isOpenOn(eventDate) || isInvalidIssueTime(startTime, endTime)) {
			throw new CoreException(ErrorType.COUPON_INVALID_CONFIGURATION);
		}
		Instant issueStartAt = CouponTime.fromKoreanTime(eventDate.atTime(startTime));
		LocalDate lastUsableDate = eventDate.plusDays(Objects.requireNonNullElse(coupon.usableDays(), usableDays) - 1L);
		return new NewCoupon(
			id,
			eventDate,
			Objects.requireNonNullElse(coupon.name(), couponName),
			Objects.requireNonNullElse(coupon.discountType(), discountType),
			Objects.requireNonNullElse(coupon.discountValue(), discountValue),
			coupon.minPaymentPrice() != null ? coupon.minPaymentPrice() : minPaymentPrice,
			coupon.maxDiscountAmount() != null ? coupon.maxDiscountAmount() : maxDiscountAmount,
			issueStartAt,
			CouponTime.fromKoreanTime(eventDate.atTime(endTime)),
			issueStartAt,
			CouponTime.fromKoreanTime(lastUsableDate.atTime(LAST_SECOND_OF_DAY)),
			Objects.requireNonNullElse(coupon.isActive(), true),
			Objects.requireNonNullElse(coupon.totalQuantity(), totalQuantity));
	}

	// 이벤트의 발급 시각 열은 초 단위로 반올림해 23:59:59.9가 읽을 수 없는 24:00:00이 되므로 소수 초도 거절
	private static boolean isInvalidIssueTime(LocalTime start, LocalTime end) {
		return start.getNano() != 0 || end.getNano() != 0
			|| start.isBefore(Coupon.EARLIEST_EVENT_ISSUE_START) || !start.isBefore(end);
	}

	private static boolean isInvalidName(String value) {
		return value.isBlank() || value.length() > Coupon.TEXT_MAX_LENGTH;
	}
}
