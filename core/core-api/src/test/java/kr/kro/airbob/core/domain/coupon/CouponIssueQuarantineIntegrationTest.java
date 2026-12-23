package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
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

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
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
	private CouponIssuanceStore store;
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
		jdbc.update("DELETE FROM coupon_issue_quarantine");
		jdbc.update("DELETE FROM outbox");
		REDIS.clear();
		REDIS.markReady();
		REDIS.createCampaign(COUPON, 100, REDIS.time().minus(Duration.ofHours(1)),
			REDIS.time().plus(Duration.ofHours(1)));
	}

	@Test
	@DisplayName("격리하면 기록과 알림을 남기고 저장 대기에서 지우며, 회원에게는 저장 중으로 보인다")
	void recordsQuarantineAndAlertThenStopsWaiting() {
		CouponIssueId issueId = confirm();

		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0));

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

		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0));
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0));
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(7));

		assertThat(quarantines()).hasSize(1);
		assertThat(alerts()).hasSize(1);
	}

	@Test
	@DisplayName("다시 저장하다 또 실패하면 같은 행을 새 원인으로 다시 격리하고 알림을 새로 남긴다")
	void quarantinesRetryingIssueAgainInTheSameRow() {
		CouponIssueId issueId = confirm();
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0));
		Object id = quarantines().getFirst().get("id");
		jdbc.update("UPDATE coupon_issue_quarantine SET status = 'RETRYING', quarantined_at = '2026-01-01'");

		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.NUMBER_CONFLICT, source(1));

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
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0));
		jdbc.update("UPDATE coupon_issue_quarantine SET status = ?", status.name());

		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(1));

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
			assertThatThrownBy(() -> quarantineService.quarantine(
				issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0)))
				.isInstanceOf(CouponRedisRejectedException.class);
		} finally {
			REDIS_CONTAINER.startRedis();
		}

		Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(() -> {
			quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND, source(0));
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		assertThat(quarantines()).hasSize(1);
		assertThat(alerts()).hasSize(1);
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
