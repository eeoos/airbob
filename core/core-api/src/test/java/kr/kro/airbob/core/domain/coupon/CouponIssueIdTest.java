package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class CouponIssueIdTest {

	@Test
	@DisplayName("발급 식별자는 글자로 바꿨다 되돌려도 마이크로초까지 같다")
	void restoresTheSameIssueFromItsValue() {
		CouponIssueId issueId = new CouponIssueId(7, 42, 3, Instant.parse("2026-12-23T01:00:00.123456Z"));

		assertThat(issueId.toValue()).isEqualTo("7:42:3:1797987600123456");
		assertThat(CouponIssueId.from(issueId.toValue())).isEqualTo(issueId);
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = {"", "7:42:3", "7:42:3:1797987600123456:1", "7:42:0:1797987600123456",
		"7:x:3:1797987600123456",
		"-7:42:3:1797987600123456", "7:42:99999999999:1797987600123456"})
	@DisplayName("발급 식별자가 아닌 글자는 거절한다")
	void rejectsOtherValues(String value) {
		assertThatThrownBy(() -> CouponIssueId.from(value)).isInstanceOf(IllegalArgumentException.class);
	}
}
