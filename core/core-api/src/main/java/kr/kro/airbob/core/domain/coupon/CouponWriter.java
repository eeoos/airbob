package kr.kro.airbob.core.domain.coupon;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

/** 쿠폰 정책의 생성과 삭제 구현 컴포넌트, 정책 잠금은 호출하는 쪽이 먼저 잡음 */
@Component
@RequiredArgsConstructor
public class CouponWriter {

	private final CouponRepository couponRepository;

	public Long create(Coupon coupon) {
		try {
			// IDENTITY 전략이라 저장 즉시 INSERT
			return couponRepository.save(coupon).getId();
		} catch (DataIntegrityViolationException exception) {
			if (isDuplicateEventDate(exception)) {
				throw new CoreException(ErrorType.COUPON_EVENT_DATE_DUPLICATE, exception);
			}
			throw exception;
		}
	}

	public void delete(Coupon coupon) {
		couponRepository.delete(coupon);
	}

	private boolean isDuplicateEventDate(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof ConstraintViolationException violation && violation.getErrorCode() == 1062) {
				String constraint = violation.getConstraintName();
				return "uk_coupon_promotion_event_date".equals(constraint)
					|| "coupon.uk_coupon_promotion_event_date".equals(constraint);
			}
		}
		return false;
	}
}
