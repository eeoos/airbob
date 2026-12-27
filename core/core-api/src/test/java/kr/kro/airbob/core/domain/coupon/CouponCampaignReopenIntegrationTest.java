package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceTerms;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;
import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 설정을 바꾸다 어느 단계에서 실패해도, 닫힌 캠페인을 DB 값으로 다시 여는 작업
 * 앞 단계(닫기, DB 변경)를 직접 만듦
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
class CouponCampaignReopenIntegrationTest extends ContainerContextTest {

	private static final long COUPON = 1L;
	private static final CouponRedisFixture REDIS = new CouponRedisFixture(CouponRedisContainer.shared());

	@Autowired
	private CouponCampaignReopenService reopenService;
	@Autowired
	private CouponIssuanceStore store;
	@Autowired
	private JdbcTemplate jdbc;

	private Instant start;
	private Instant end;
	private long promotionId;

	@DynamicPropertySource
	static void couponRedis(DynamicPropertyRegistry registry) {
		registry.add("coupon.redis.host", () -> CouponRedisContainer.shared().properties().host());
		registry.add("coupon.redis.port", () -> CouponRedisContainer.shared().properties().port());
	}

	@AfterAll
	static void disconnect() {
		REDIS.close();
	}

	@BeforeEach
	void prepareCampaignBeforeStart() {
		jdbc.update("DELETE FROM coupon");
		REDIS.clear();
		REDIS.markReady();
		start = REDIS.time().plus(Duration.ofHours(1));
		end = start.plus(Duration.ofHours(1));
		promotionId = PromotionFixture.insert(jdbc);
		jdbc.update(
			"""
				INSERT INTO coupon (id, promotion_id, event_date, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
				issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
				VALUES (?, ?, '2026-01-01', '쿠폰', 'FIXED_AMOUNT', 1000, 1, 10, ?, ?, NOW(6), NOW(6) + INTERVAL 30 DAY, NOW(6), NOW(6),
				NOW(6))
				""",
			COUPON, promotionId, utc(start), utc(end));
		REDIS.createCampaign(COUPON, 10, start, end);
	}

	@Test
	@DisplayName("새 수량을 저장하기 전에 실패하면 원래 수량으로 다시 연다")
	void reopensWithTheOldQuantityWhenNothingWasSaved() {
		store.close(terms(10));

		reopenService.reopenClosed();

		assertThat(REDIS.campaign(COUPON)).containsEntry("total", "10").doesNotContainKey("closed");
		assertThat(store.readClosed()).isEmpty();
		assertIssuesExactly(10);
	}

	@Test
	@DisplayName("새 수량과 기간을 저장한 뒤 실패하면 그 값으로 다시 연다")
	void reopensWithTheSavedTerms() {
		Instant newStart = start.plus(Duration.ofDays(1));
		Instant newEnd = end.plus(Duration.ofDays(1));
		store.close(terms(10));
		jdbc.update("UPDATE coupon SET total_quantity = 5, issue_start_at = ?, issue_end_at = ? WHERE id = ?",
			utc(newStart), utc(newEnd), COUPON);

		reopenService.reopenClosed();

		assertThat(REDIS.campaign(COUPON)).containsEntry("start", CouponRedisFixture.micros(newStart))
			.containsEntry("end", CouponRedisFixture.micros(newEnd));
		assertIssuesExactly(5);
	}

	@Test
	@DisplayName("다시 열리기 전에 발급 시작 시각이 지나면 닫힘으로 답한다")
	void answersClosedUntilReopened() {
		store.close(terms(10));
		start();

		assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.CLOSED);

		reopenService.reopenClosed();
		assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.CONFIRMED);
	}

	@ParameterizedTest
	@ValueSource(strings = {"UPDATE coupon SET is_active = 0", "UPDATE coupon SET stock_prepared_at = NULL",
		"DELETE FROM coupon"})
	@DisplayName("비활성이거나 미준비거나 지워진 캠페인은 열지 않고 발급 정보를 지운다")
	void removesInformationOfHiddenCampaign(String change) {
		store.close(terms(10));
		jdbc.update(change);

		reopenService.reopenClosed();

		assertThat(REDIS.campaign(COUPON)).isEmpty();
		assertThat(store.readClosed()).isEmpty();
	}

	@Test
	@DisplayName("이벤트를 끄거나 켜는 중이면 기다리지 않고 닫힌 채 두고, 끝난 뒤 바뀐 이벤트의 상태를 따른다")
	void followsPromotionAfterItIsSwitched() throws SQLException {
		store.close(terms(10));
		start();

		reopenWhile("UPDATE promotion SET is_active = 0 WHERE id = " + promotionId);
		assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.ENDED);

		store.close(terms(10));
		reopenWhile("UPDATE promotion SET is_active = 1 WHERE id = " + promotionId);
		assertIssuesExactly(10);
	}

	@Test
	@DisplayName("다른 트랜잭션이 바꾸는 중이면 기다리지 않고 닫힌 채 두고, 끝난 뒤 바뀐 값으로 연다")
	void skipsCampaignBeingChanged() throws SQLException {
		store.close(terms(10));

		reopenWhile("UPDATE coupon SET total_quantity = 5 WHERE id = " + COUPON);

		assertIssuesExactly(5);
	}

	/** change를 커밋하기 전에 한 번, 커밋한 뒤에 한 번 다시 열기를 실행 */
	private void reopenWhile(String change) throws SQLException {
		try (Connection connection = DriverManager.getConnection(SharedContainers.MYSQL.getJdbcUrl(),
			SharedContainers.MYSQL.getUsername(), SharedContainers.MYSQL.getPassword())) {
			connection.setAutoCommit(false);
			connection.createStatement().executeUpdate(change);

			long startedAt = System.nanoTime();
			reopenService.reopenClosed();

			assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(5));
			assertThat(REDIS.campaign(COUPON)).containsEntry("closed", "1").containsEntry("total", "10");
			assertThat(store.readClosed()).containsExactly(COUPON);
			connection.commit();
		}

		reopenService.reopenClosed();
	}

	private void assertIssuesExactly(int total) {
		start();
		List<Result> results = LongStream.rangeClosed(1, total + 1)
			.mapToObj(member -> store.issue(COUPON, member).result()).toList();
		assertThat(results.subList(0, total)).containsOnly(Result.CONFIRMED);
		assertThat(results.getLast()).isEqualTo(Result.SOLD_OUT);
	}

	/** 발급 시작 시각이 지난 상태 */
	private void start() {
		REDIS.changeStart(COUPON, REDIS.time().minusSeconds(1));
		jdbc.update("UPDATE coupon SET issue_start_at = NOW(6) - INTERVAL 1 SECOND WHERE id = ?", COUPON);
	}

	private CouponIssuanceTerms terms(int total) {
		return new CouponIssuanceTerms(COUPON, total, start, end);
	}

	private static LocalDateTime utc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}
}
