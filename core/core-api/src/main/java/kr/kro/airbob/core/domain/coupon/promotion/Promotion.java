package kr.kro.airbob.core.domain.coupon.promotion;

import java.time.LocalDate;
import java.time.LocalTime;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import kr.kro.airbob.core.domain.coupon.DiscountType;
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
}
