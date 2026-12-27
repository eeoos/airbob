package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.sql.SQLException;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
class CouponWriterTest {

	private final Coupon coupon = Coupon.builder().name("이벤트 쿠폰").build();

	@Mock
	private CouponRepository couponRepository;
	@InjectMocks
	private CouponWriter couponWriter;

	@Test
	@DisplayName("한 이벤트의 날짜 유일 키 위반은 원인 예외를 이은 COUPON_EVENT_DATE_DUPLICATE로 바꾼다")
	void translatesDuplicateEventDateWithItsCause() {
		DataIntegrityViolationException failure = violation(1062, "coupon.uk_coupon_promotion_event_date");
		given(couponRepository.save(coupon)).willThrow(failure);

		assertThatThrownBy(() -> couponWriter.create(coupon))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.COUPON_EVENT_DATE_DUPLICATE))
			.hasCause(failure);
	}

	@ParameterizedTest
	@CsvSource({"1062, coupon.PRIMARY", "1048, "})
	@DisplayName("다른 유일 키나 다른 제약의 위반은 이벤트 날짜 중복으로 바꾸지 않고 그대로 던진다")
	void keepsOtherConstraintViolations(int errorCode, String constraint) {
		DataIntegrityViolationException failure = violation(errorCode, constraint);
		given(couponRepository.save(coupon)).willThrow(failure);

		assertThatThrownBy(() -> couponWriter.create(coupon)).isSameAs(failure);
	}

	private DataIntegrityViolationException violation(int errorCode, String constraint) {
		return new DataIntegrityViolationException("Constraint violation", new ConstraintViolationException(
			"Constraint violation", new SQLException("Constraint violation", "23000", errorCode), constraint));
	}
}
