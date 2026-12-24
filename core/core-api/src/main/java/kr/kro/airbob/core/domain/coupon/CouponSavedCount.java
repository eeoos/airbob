package kr.kro.airbob.core.domain.coupon;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 캠페인별로 저장된 발급 수, 저장된 발급이 없는 캠페인은 행도 없음
 * 묶음 저장이 SQL로 올리고 여기서는 읽기만 함
 */
@Entity
@Table(name = "coupon_saved_count")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CouponSavedCount {

	@Id
	private Long couponId;

	@Column(nullable = false)
	private Integer savedCount;
}
