package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.domain.operatoralert.OperatorAlertOutboxPublisher;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;

/**
 * 격리 기록과 운영자 알림, 저장 대기에서 지우기
 * Redis를 멈추는 테스트가 있어 자기 Redis 컨테이너 사용
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
class CouponIssueQuarantineIntegrationTest extends ContainerContextTest {

	private static final long COUPON = 1L;
	private static final long MEMBER = 999_999L;
	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@Autowired
	private CouponIssueQuarantineService quarantineService;
	@Autowired
	private CouponIssueSavingService savingService;
	@Autowired
	private CouponIssuanceStore store;
	@MockitoSpyBean
	private OperatorAlertOutboxPublisher alertPublisher;
	@Autowired
	private JdbcTemplate jdbc;

	@DynamicPropertySource
	static void couponRedis(DynamicPropertyRegistry registry) {
		registry.add("coupon.redis.host", () -> REDIS_CONTAINER.properties().host());
		registry.add("coupon.redis.port", () -> REDIS_CONTAINER.properties().port());
	}

	@AfterAll
	static void stopRedis() {
		REDIS.close();
		REDIS_CONTAINER.stop();
	}

	@BeforeEach
	void setUp() {
		for (String table : List.of("coupon_issue_quarantine", "outbox", "coupon_saved_count", "member_coupon",
			"coupon", "member")) {
			jdbc.update("DELETE FROM " + table);
		}
		REDIS.clear();
		REDIS.markReady();
		REDIS.createCampaign(COUPON, 100, REDIS.time().minus(Duration.ofHours(1)),
			REDIS.time().plus(Duration.ofHours(1)));
	}

	@Test
	@DisplayName("격리하면 기록과 알림을 남기고 저장 대기에서 지우며, 회원에게는 저장 중으로 보인다")
	void recordsQuarantineAndAlertThenStopsWaiting() {
		CouponIssueId issueId = confirm();

		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0);

		assertThat(quarantines()).singleElement().satisfies(row -> assertThat(row)
			.containsEntry("coupon_id", COUPON).containsEntry("member_id", MEMBER)
			.containsEntry("issue_number", issueId.issueNumber())
			.containsEntry("cause", "MEMBER_NOT_FOUND").containsEntry("status", "QUARANTINED"));
		assertThat(alerts()).singleElement().asString()
			.contains("\"kind\":\"COUPON_ISSUE_QUARANTINED\"", "\"summary_code\":\"COUPON_ISSUE_SAVE_FAILED\"",
				"\"source_topic\":\"COUPON_ISSUANCE.events\"", "\"source_offset\":0")
			.doesNotContain(issueId.toValue());
		assertThat(REDIS.waiting("pending")).isEmpty();
		assertThat(REDIS.waiting("publish-due")).isEmpty();
		assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVING);
	}

	@Test
	@DisplayName("같은 발급이 여러 번 격리돼도 기록과 알림은 하나다")
	void recordsOnceForTheSameIssue() {
		CouponIssueId issueId = confirm();

		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0);
		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0);
		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 7);

		assertThat(quarantines()).hasSize(1);
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("다시 저장하다 또 실패하면 같은 행을 새 원인으로 다시 격리하고 알림을 새로 남긴다")
	void quarantinesRetryingIssueAgainInTheSameRow() {
		CouponIssueId issueId = confirm();
		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0);
		Object id = quarantines().getFirst().get("id");
		jdbc.update("UPDATE coupon_issue_quarantine SET status = 'RETRYING', quarantined_at = '2026-01-01'");

		quarantine(issueId, CouponIssueQuarantineCause.NUMBER_CONFLICT, 1);

		assertThat(quarantines()).singleElement().satisfies(row -> {
			assertThat(row).containsEntry("id", id).containsEntry("status", "QUARANTINED")
				.containsEntry("cause", "NUMBER_CONFLICT");
			assertThat(row.get("quarantined_at").toString()).doesNotStartWith("2026-01-01");
		});
		assertThat(alerts()).hasSize(2);
	}

	@ParameterizedTest
	@EnumSource(value = CouponIssueQuarantineStatus.class, names = {"SAVED", "CANCELING", "CANCELED"})
	@DisplayName("이미 저장됐거나 취소한 발급의 뒤늦은 격리는 상태를 되돌리지 않고 알리지도 않는다")
	void keepsClosedQuarantine(CouponIssueQuarantineStatus status) {
		CouponIssueId issueId = confirm();
		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0);
		jdbc.update("UPDATE coupon_issue_quarantine SET status = ?", status.name());

		quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 1);

		assertThat(quarantines()).singleElement()
			.satisfies(row -> assertThat(row).containsEntry("status", status.name()));
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("Redis가 멈춰 저장 대기에서 지우지 못하면 실패로 알리고, 다시 부르면 알림을 늘리지 않고 지운다")
	void failsUntilRedisStopsWaiting() {
		CouponIssueId issueId = confirm();
		REDIS_CONTAINER.killRedis();
		try {
			assertThatThrownBy(() -> quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0))
				.isInstanceOf(CouponRedisRejectedException.class);
			// Redis보다 먼저 커밋해야 저장 대기에서 사라진 발급이 기록 없이 남지 않음
			assertThat(quarantines()).hasSize(1);
			assertThat(alerts()).hasSize(1);
		} finally {
			REDIS_CONTAINER.startRedis();
		}

		Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(() -> {
			quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0);
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		assertThat(quarantines()).hasSize(1);
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("알림을 남기지 못하면 격리 기록도 남기지 않고 저장 대기에 그대로 둔다")
	void rollsBackQuarantineWithoutAlert() {
		CouponIssueId issueId = confirm();
		willThrow(new IllegalStateException("outbox failed")).given(alertPublisher).append(any());

		assertThatThrownBy(() -> quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, 0))
			.isInstanceOf(IllegalStateException.class);

		assertThat(quarantines()).isEmpty();
		assertThat(alerts()).isEmpty();
		assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue());
	}

	@Test
	@DisplayName("다시 발행한 사본으로 이미 저장된 발급은 뒤늦게 격리하지도 알리지도 않는다")
	void doesNotQuarantineSavedIssue() {
		insertMemberAndCoupon();
		CouponIssueId issueId = confirm();
		savingService.save(List.of(issueId));

		quarantine(issueId, CouponIssueQuarantineCause.UNREADABLE_MESSAGE, 0);

		assertThat(quarantines()).isEmpty();
		assertThat(alerts()).isEmpty();
		assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVED);
	}

	@Test
	@DisplayName("다시 저장을 기다리는 동안 앞선 실패가 늦게 다시 와도 격리로 되돌리지 않아 그 뒤에 저장된다")
	void ignoresEarlierFailureWhileRetrying() {
		insertMemberAndCoupon();
		CouponIssueId issueId = confirm();
		Instant failedAt = Instant.now();
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, failedAt, source(0));
		jdbc.update("UPDATE coupon_issue_quarantine SET status = 'RETRYING'");
		REDIS.addPending(issueId.toValue(), REDIS.time());

		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, failedAt, source(0));

		assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue());
		assertThat(savingService.save(List.of(issueId))).isEmpty();
		assertThat(quarantines()).singleElement().satisfies(row -> assertThat(row).containsEntry("status", "SAVED"));
		assertThat(alerts()).hasSize(1);
		assertThat(store.find(COUPON, MEMBER)).isEqualTo(CouponIssueLookup.SAVED);
	}

	@Test
	@DisplayName("어느 발급인지 모르는 메시지는 기록 없이 알림만 남긴다")
	void onlyAlertsForUnidentifiedMessage() {
		quarantineService.alertUnidentified(source(3));

		assertThat(quarantines()).isEmpty();
		assertThat(alerts()).singleElement().asString().contains("\"source_offset\":3");
	}

	private CouponIssueId confirm() {
		return store.issue(COUPON, MEMBER).issueId().orElseThrow();
	}

	/** 방금 저장에 실패한 발급의 격리 */
	private void quarantine(CouponIssueId issueId, CouponIssueQuarantineCause cause, long offset) {
		quarantineService.quarantine(issueId, cause, Instant.now(), source(offset));
	}

	private void insertMemberAndCoupon() {
		jdbc.update("""
			INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
			VALUES (?, '회원', 'ACTIVE', 'MEMBER', NOW(6), 'member@test.invalid', 'synthetic', NOW(6))
			""", MEMBER);
		jdbc.update("""
			INSERT INTO coupon (id, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
			issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
			VALUES (?, '쿠폰', 'FIXED_AMOUNT', 1000, 1, 100, NOW(6), NOW(6) + INTERVAL 1 DAY, NOW(6),
			NOW(6) + INTERVAL 30 DAY, NOW(6), NOW(6), NOW(6))
			""", COUPON);
	}

	private OperatorAlertSourcePosition source(long offset) {
		return new OperatorAlertSourcePosition(CouponIssueConfirmedV1.TOPIC, 0, offset);
	}

	private List<Map<String, Object>> quarantines() {
		return jdbc.queryForList("SELECT * FROM coupon_issue_quarantine");
	}

	private List<String> alerts() {
		return jdbc.queryForList("SELECT payload FROM outbox ORDER BY id", String.class);
	}
}
