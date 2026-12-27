package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.LongStream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import kr.kro.airbob.ContextTest;
import kr.kro.airbob.core.domain.coupon.promotion.PromotionCouponScheduler;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueJudgment.Result;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;
import kr.kro.airbob.testsupport.StoppableMySqlContainer;

/**
 * 발급이 멈춘 원인마다 운영자 알림이 한 번 남는지 확인
 * MySQL과 쿠폰 전용 Redis를 멈췄다 살리므로 둘 다 자기 컨테이너 사용
 * test 프로필에서는 주기 작업이 돌지 않아 감시를 직접 부름
 */
@SpringBootTest(properties = {
	"spring.cloud.aws.s3.enabled=false",
	// 로컬 compose의 일반 Redis에 붙지 않도록 닫힌 포트
	"spring.data.redis.port=1",
	// 멈춘 DB에 대한 시도를 짧게 끝냄
	"spring.datasource.hikari.connection-timeout=1000"
})
@ActiveProfiles("test")
@MockElasticsearchAndS3
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CouponIssuanceStopMonitorIntegrationTest extends ContextTest {

	private static final long COUPON = 1L;
	private static final long OTHER_COUPON = 2L;
	private static final StoppableMySqlContainer MYSQL = new StoppableMySqlContainer("airbobdb_coupon_monitor");
	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		MYSQL.start();
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@Autowired
	private CouponIssueSavingService savingService;
	@Autowired
	private CouponIssueSaver saver;
	@Autowired
	private CouponIssuanceStopRecorder stopRecorder;
	@Autowired
	private CouponIssuanceStore store;
	@Autowired
	private Clock clock;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private ApplicationContext context;
	@Autowired
	private KafkaListenerEndpointRegistry listeners;
	private CouponIssuanceStopMonitorService monitor;

	@DynamicPropertySource
	static void containers(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL::getUsername);
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("coupon.redis.host", () -> REDIS_CONTAINER.properties().host());
		registry.add("coupon.redis.port", () -> REDIS_CONTAINER.properties().port());
	}

	@AfterAll
	static void stopContainers() {
		REDIS.close();
		REDIS_CONTAINER.stop();
		MYSQL.stop();
	}

	@BeforeEach
	void setUp() {
		for (String table : List.of("coupon_issue_outage", "coupon_saved_count", "outbox", "member_coupon", "coupon",
			"member")) {
			jdbc.update("DELETE FROM " + table);
		}
		jdbc.batchUpdate("""
			INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
			VALUES (?, '회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic', NOW(6))
			""", LongStream.rangeClosed(1, 100).mapToObj(id -> new Object[] {id}).toList());
		REDIS.clear();
		REDIS.markReady();
		for (long couponId : new long[] {COUPON, OTHER_COUPON}) {
			jdbc.update(
				"""
					INSERT INTO coupon (id, promotion_id, event_date, name, discount_type, discount_value, is_active, total_quantity, issue_start_at,
					issue_end_at, usable_from, usable_until, stock_prepared_at, created_at, updated_at)
					VALUES (?, ?, '2026-01-01', '쿠폰', 'FIXED_AMOUNT', 1000, 1, 1000, NOW(6), NOW(6) + INTERVAL 1 DAY, NOW(6),
					NOW(6) + INTERVAL 30 DAY, NOW(6), NOW(6), NOW(6))
					""",
				couponId, PromotionFixture.insert(jdbc));
			REDIS.createCampaign(couponId, 1000, REDIS.time().minus(Duration.ofHours(1)), endOfIssuance());
		}
		restartApplication();
	}

	@Test
	@DisplayName("test 프로필에서는 쿠폰 발급의 주기 작업과 저장 소비자가 돌지 않는다")
	void keepsBackgroundWorkStoppedInTestProfile() {
		assertThat(context.getBeanNamesForType(CouponIssuanceScheduler.class)).as("the scheduler exists").hasSize(1);
		assertThat(context.getBeanNamesForType(PromotionCouponScheduler.class))
			.as("the promotion coupon scheduler exists")
			.hasSize(1);
		assertThat(context.getBeanNamesForType(ScheduledAnnotationBeanPostProcessor.class))
			.as("but nothing runs its @Scheduled methods").isEmpty();
		assertThat(listeners.getListenerContainer("coupon-issue-saving")).as("the saving consumer")
			.isNotNull().returns(false, MessageListenerContainer::isRunning);
	}

	@Test
	@DisplayName("DB가 멈춰 저장이 밀리면, DB가 살아난 뒤 원인이 풀렸어도 알림이 하나 남고 발급이 다시 열린다")
	void alertsSaveDelayAfterDatabaseRecovers() {
		CouponIssueId waiting = confirm(COUPON, 1);
		REDIS.addPending(waiting.toValue(), REDIS.time().minusSeconds(31));
		MYSQL.halt();
		try {
			assertThatThrownBy(monitor::monitor).as("the alert needs the database").isInstanceOf(Exception.class);
			assertThatThrownBy(monitor::monitor).isInstanceOf(Exception.class);

			assertThat(REDIS.stops()).containsOnlyKeys("SAVE_DELAYED");
			assertThat(store.issue(OTHER_COUPON, 2).result()).isEqualTo(Result.SAVE_DELAYED);
		} finally {
			resumeDatabase();
		}
		savingService.save(List.of(waiting));

		monitorTimes(3);

		assertAlerts("COUPON_ISSUE_SAVE_DELAYED");
		assertThat(REDIS.stops()).isEmpty();
		assertThat(store.issue(OTHER_COUPON, 2).result()).isEqualTo(Result.CONFIRMED);
	}

	@Test
	@DisplayName("저장 지연이 이어지는 동안 알림은 하나이고, 풀렸다가 다시 밀리면 하나 더 남는다")
	void alertsAgainWhenSaveDelayReturns() {
		CouponIssueId first = confirm(COUPON, 1);
		CouponIssueId second = confirm(COUPON, 2);
		REDIS.addPending(first.toValue(), REDIS.time().minusSeconds(31));
		monitorTimes(3);
		assertAlerts("COUPON_ISSUE_SAVE_DELAYED");

		savingService.save(List.of(first));
		monitorTimes(2);
		REDIS.addPending(second.toValue(), REDIS.time().minusSeconds(31));
		monitorTimes(3);

		assertAlerts("COUPON_ISSUE_SAVE_DELAYED", "COUPON_ISSUE_SAVE_DELAYED");
	}

	@Test
	@DisplayName("저장은 끝났는데 저장됨 표시만 실패한 발급은 다음 감시에서 정리돼 발급이 다시 열린다")
	void marksSavedIssuesLeftPending() {
		CouponIssueId saved = confirm(COUPON, 1);
		saver.save(List.of(saved));
		REDIS.addPending(saved.toValue(), REDIS.time().minusSeconds(31));
		assertThat(store.issue(OTHER_COUPON, 2).result()).isEqualTo(Result.SAVE_DELAYED);

		monitor.monitor();

		assertThat(store.find(COUPON, 1)).isEqualTo(CouponIssueLookup.SAVED);
		assertThat(REDIS.waiting("pending")).isEmpty();
		assertThat(REDIS.waiting("publish-due")).isEmpty();
		assertThat(store.issue(OTHER_COUPON, 2).result()).isEqualTo(Result.CONFIRMED);
	}

	@Test
	@DisplayName("저장된 발급을 정리해도 저장되지 않은 발급은 그대로 두고 계속 멈춘다")
	void keepsUnsavedIssuesPending() {
		CouponIssueId saved = confirm(COUPON, 1);
		CouponIssueId unsaved = confirm(COUPON, 2);
		saver.save(List.of(saved));
		for (CouponIssueId issueId : List.of(saved, unsaved)) {
			REDIS.addPending(issueId.toValue(), REDIS.time().minusSeconds(31));
		}

		monitor.monitor();

		assertThat(REDIS.waiting("pending")).containsExactly(unsaved.toValue());
		assertThat(store.find(COUPON, 2)).isEqualTo(CouponIssueLookup.SAVING);
		assertThat(store.issue(OTHER_COUPON, 3).result()).isEqualTo(Result.SAVE_DELAYED);
		assertAlerts("COUPON_ISSUE_SAVE_DELAYED");
	}

	@Test
	@DisplayName("발급 기록을 통째로 잃으면 알림이 하나 남고, 감시를 되풀이해도 스스로 열지 않는다")
	void alertsLostRecordsWithoutReopening() {
		REDIS.clear();

		assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.NOT_READY);
		assertThat(store.issue(OTHER_COUPON, 1).result()).isEqualTo(Result.NOT_READY);
		monitorTimes(3);

		assertAlerts("COUPON_ISSUE_RECORDS_LOST");
		assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.NOT_READY);
	}

	@Test
	@DisplayName("발급 정보가 없는 캠페인에 요청이 몰려도 그 캠페인의 알림은 하나만 남는다")
	void alertsMissingCampaignOnce() {
		REDIS.deleteCampaign(COUPON);

		for (long member = 1; member <= 100; member++) {
			assertThat(store.issue(COUPON, member).result()).isEqualTo(Result.DATABASE_REQUIRED);
			store.recordCampaignMissing(COUPON, endOfIssuance());
			if (member % 40 == 0) {
				monitor.monitor();
			}
		}
		monitor.monitor();
		assertAlerts("COUPON_CAMPAIGN_RECORDS_MISSING");

		REDIS.deleteCampaign(OTHER_COUPON);
		store.recordCampaignMissing(OTHER_COUPON, endOfIssuance());
		monitorTimes(2);
		assertAlerts("COUPON_CAMPAIGN_RECORDS_MISSING", "COUPON_CAMPAIGN_RECORDS_MISSING");
	}

	@Test
	@DisplayName("Redis가 데이터를 둔 채 멈추면 세 번째 실패에서 알림이 하나 남고, 앱이 다시 떠도 늘지 않는다")
	void alertsRedisOutageOnceAcrossRestart() {
		REDIS_CONTAINER.killRedis();
		try {
			monitorTimes(2);
			assertAlerts();
			monitorTimes(2);
			assertAlerts("COUPON_ISSUE_STORE_UNAVAILABLE");

			restartApplication();
			monitorTimes(4);
			assertAlerts("COUPON_ISSUE_STORE_UNAVAILABLE");
		} finally {
			resumeRedis();
		}
		monitorTimes(2);

		assertThat(outages()).isZero();
		assertThat(store.issue(COUPON, 1).result()).isEqualTo(Result.CONFIRMED);
		assertAlerts("COUPON_ISSUE_STORE_UNAVAILABLE");
	}

	@Test
	@DisplayName("살아난 Redis가 다시 멈추면 알림이 하나 더 남는다")
	void alertsAgainWhenRedisStopsAgain() {
		for (int outage = 1; outage <= 2; outage++) {
			REDIS_CONTAINER.killRedis();
			try {
				monitorTimes(3);
			} finally {
				resumeRedis();
			}
			monitor.monitor();
			assertThat(alerts()).hasSize(outage);
		}
	}

	@Test
	@DisplayName("앱이 멈춘 사이 Redis가 살아났으면 다시 뜬 앱이 장애 기록을 지워 다음 장애를 새로 알린다")
	void clearsOutageLeftByPreviousApplication() {
		REDIS_CONTAINER.killRedis();
		try {
			monitorTimes(3);
		} finally {
			resumeRedis();
		}
		restartApplication();

		monitor.monitor();

		assertThat(outages()).isZero();
	}

	@Test
	@DisplayName("Redis가 연결은 받고 답하지 않아도 멈춘 것으로 알린다")
	void alertsRedisThatDoesNotAnswer() {
		REDIS_CONTAINER.freezeRedis();
		try {
			monitorTimes(3);
		} finally {
			REDIS_CONTAINER.resumeRedis();
		}

		assertAlerts("COUPON_ISSUE_STORE_UNAVAILABLE");
	}

	@Test
	@DisplayName("Redis 메모리가 차서 새 발급을 거절하는 동안도 멈춘 것으로 알린다")
	void alertsRedisWithoutMemory() {
		REDIS_CONTAINER.redisCli("config", "set", "maxmemory", "1");
		try {
			monitorTimes(3);
		} finally {
			REDIS_CONTAINER.redisCli("config", "set", "maxmemory", "256mb");
		}

		assertAlerts("COUPON_ISSUE_STORE_UNAVAILABLE");
	}

	@Test
	@DisplayName("세 번 이어지지 않은 짧은 끊김은 알리지 않는다")
	void ignoresShortDisconnections() {
		for (int disconnection = 0; disconnection < 2; disconnection++) {
			REDIS_CONTAINER.killRedis();
			try {
				monitorTimes(2);
			} finally {
				resumeRedis();
			}
			monitor.monitor();
		}

		assertAlerts();
	}

	@Test
	@DisplayName("Redis가 응답했으면 그때 DB가 멈춰 있었어도 끊김을 처음부터 다시 세어 알리지 않는다")
	void countsFromStartAfterRedisResponds() {
		REDIS_CONTAINER.killRedis();
		try {
			monitorTimes(2);
		} finally {
			resumeRedis();
		}
		MYSQL.halt();
		try {
			assertThatThrownBy(monitor::monitor).as("clearing the outage needs the database")
				.isInstanceOf(Exception.class);
		} finally {
			resumeDatabase();
		}
		REDIS_CONTAINER.killRedis();
		try {
			monitorTimes(2);
		} finally {
			resumeRedis();
		}

		assertAlerts();
	}

	@Test
	@DisplayName("Redis와 DB가 함께 멈춰 알림을 남기지 못했으면, Redis가 먼저 살아나도 DB가 살아난 뒤 알림을 남긴다")
	void alertsRedisOutageAfterDatabaseRecovers() {
		MYSQL.halt();
		try {
			REDIS_CONTAINER.killRedis();
			try {
				monitorTimes(2);
				assertThatThrownBy(monitor::monitor).as("the alert needs the database").isInstanceOf(Exception.class);
			} finally {
				resumeRedis();
			}
			assertThatThrownBy(monitor::monitor).as("the alert needs the database").isInstanceOf(Exception.class);
		} finally {
			resumeDatabase();
		}

		monitorTimes(2);

		assertAlerts("COUPON_ISSUE_STORE_UNAVAILABLE");
		assertThat(outages()).isZero();
	}

	/** 이어진 실패 횟수처럼 앱의 메모리에만 있는 값이 사라진 상태 */
	private void restartApplication() {
		monitor = new CouponIssuanceStopMonitorService(store, saver, stopRecorder, clock);
	}

	private void monitorTimes(int times) {
		for (int time = 0; time < times; time++) {
			monitor.monitor();
		}
	}

	private void resumeDatabase() {
		MYSQL.resume();
		Awaitility.await().atMost(Duration.ofSeconds(60)).ignoreExceptions()
			.until(() -> jdbc.queryForObject("SELECT 1", Integer.class) == 1);
	}

	private void resumeRedis() {
		REDIS_CONTAINER.startRedis();
		Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions()
			.until(() -> store.find(COUPON, 1) != null);
	}

	private CouponIssueId confirm(long couponId, long memberId) {
		CouponIssueJudgment judgment = store.issue(couponId, memberId);
		return judgment.issueId().orElseThrow(() -> new AssertionError("not confirmed: " + judgment.result()));
	}

	private Instant endOfIssuance() {
		return REDIS.time().plus(Duration.ofHours(1));
	}

	private void assertAlerts(String... summaryCodes) {
		assertThat(alerts()).containsExactlyInAnyOrder(summaryCodes);
	}

	private List<String> alerts() {
		return jdbc.queryForList("""
			SELECT payload ->> '$.payload.summary_code' FROM outbox
			WHERE payload ->> '$.payload.kind' = 'COUPON_ISSUANCE_STOPPED'
			""", String.class);
	}

	private int outages() {
		return jdbc.queryForObject("SELECT COUNT(*) FROM coupon_issue_outage", Integer.class);
	}
}
