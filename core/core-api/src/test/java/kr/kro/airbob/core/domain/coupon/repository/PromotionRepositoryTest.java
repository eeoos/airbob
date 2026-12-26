package kr.kro.airbob.core.domain.coupon.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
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
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.promotion.Promotion;
import kr.kro.airbob.testsupport.ContainerDataJpaTest;

/**
 * JVM 기본 시간대가 UTC가 아닌 개발자 PC에서 앱을 띄운 상황
 * DB 연결이 처음 맺어질 때의 시간대를 기억하므로 컨텍스트가 뜨기 전에 바꾸고 클래스가 끝나면 되돌림
 */
@ContainerDataJpaTest
@ActiveProfiles("test")
@Import({ClockConfiguration.class, JpaAuditingConfiguration.class, QueryDslConfiguration.class})
@DisplayName("JVM 기본 시간대가 Asia/Seoul일 때의 이벤트 저장소")
class PromotionRepositoryTest {

	private static final TimeZone ORIGINAL_TIME_ZONE = TimeZone.getDefault();

	@Autowired
	private PromotionRepository repository;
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
	@DisplayName("DB에 있는 날짜와 발급 시각을 그대로 읽는다")
	void readsStoredDatesAndTimes() {
		jdbc.update("""
			INSERT INTO promotion (id, name, coupon_name, start_date, end_date, is_active, display_order, discount_type,
			discount_value, total_quantity, issue_start_time, issue_end_time, usable_days, created_at, updated_at)
			VALUES (1, '이벤트', '쿠폰', '2026-12-25', '9999-12-31', 0, 1, 'PERCENTAGE', 10, 100, '01:00:00', '23:59:59', 1,
			NOW(6), NOW(6))
			""");

		Promotion promotion = repository.findById(1L).orElseThrow();

		assertThat(promotion.getStartDate()).isEqualTo(LocalDate.of(2026, 12, 25));
		assertThat(promotion.getEndDate()).isEqualTo(LocalDate.of(9999, 12, 31));
		assertThat(promotion.getIssueStartTime()).isEqualTo(LocalTime.of(1, 0));
		assertThat(promotion.getIssueEndTime()).isEqualTo(LocalTime.of(23, 59, 59));
	}

	@Test
	@DisplayName("보낸 날짜와 발급 시각을 그대로 저장한다")
	void storesGivenDatesAndTimes() {
		repository.saveAndFlush(Promotion.builder().name("이벤트").couponName("쿠폰")
			.startDate(LocalDate.of(2026, 12, 25)).endDate(LocalDate.of(9999, 12, 31)).displayOrder(1)
			.discountType(DiscountType.PERCENTAGE).discountValue(10).totalQuantity(100)
			.issueStartTime(LocalTime.of(1, 0)).issueEndTime(LocalTime.of(22, 0, 1)).usableDays(7).build());

		assertThat(jdbc.queryForObject(
			"SELECT CONCAT_WS('~', start_date, end_date, issue_start_time, issue_end_time) FROM promotion",
			String.class))
			.isEqualTo("2026-12-25~9999-12-31~01:00:00~22:00:01");
	}
}
