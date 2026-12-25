package kr.kro.airbob.core.domain.coupon.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalTime;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import kr.kro.airbob.core.api.config.ClockConfiguration;
import kr.kro.airbob.core.api.config.JpaAuditingConfiguration;
import kr.kro.airbob.core.api.config.QueryDslConfiguration;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicy;
import kr.kro.airbob.core.domain.coupon.daily.DailyCouponPolicyPatch;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

/**
 * JVM 기본 시간대가 UTC가 아닌 개발자 PC에서 앱을 띄운 상황
 * DB 연결이 처음 맺어질 때의 시간대를 기억하므로 컨텍스트가 뜨기 전에 바꾸고 클래스가 끝나면 되돌림
 */
@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class})
@DisplayName("JVM 기본 시간대가 Asia/Seoul일 때의 이벤트 기본값 저장소")
class DailyCouponPolicyRepositoryTest {

	private static final TimeZone ORIGINAL_TIME_ZONE = TimeZone.getDefault();

	@Autowired
	private DailyCouponPolicyRepository repository;
	@Autowired
	private JdbcTemplate jdbc;

	@BeforeAll
	static void useKoreanTimeZone() {
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
	}

	@AfterAll
	static void restoreTimeZone() {
		TimeZone.setDefault(ORIGINAL_TIME_ZONE);
	}

	@Test
	@DisplayName("마이그레이션이 넣은 발급 시각을 12:00:00과 23:59:59로 읽고, 바꾼 발급 시각도 보낸 그대로 저장한다")
	void keepsIssueTimesRegardlessOfTimeZone() {
		DailyCouponPolicy policy = repository.findById(DailyCouponPolicy.ID).orElseThrow();
		assertThat(policy.getIssueStartTime()).isEqualTo(LocalTime.of(12, 0));
		assertThat(policy.getIssueEndTime()).isEqualTo(LocalTime.of(23, 59, 59));

		policy.update(new DailyCouponPolicyPatch(null, null, null, null, null, null, null,
			LocalTime.of(13, 30), LocalTime.of(22, 0, 1)));
		repository.flush();

		assertThat(jdbc.queryForObject(
			"SELECT CONCAT(issue_start_time, '~', issue_end_time) FROM daily_coupon_policy", String.class))
			.isEqualTo("13:30:00~22:00:01");
	}
}
