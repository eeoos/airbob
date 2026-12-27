package kr.kro.airbob.core.domain.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.coupon.monitoring.CouponIssueMetricRecorder;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssueLookup;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.support.cursor.dto.CursorRequest;
import kr.kro.airbob.testsupport.CouponRedisContainer;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;
import kr.kro.airbob.testsupport.SharedContainers;

/**
 * 확정된 발급 묶음을 MySQL에 저장하고 Redis에 표시하는 규칙
 * 저장 규칙은 유일 키·외래 키와 트랜잭션에 기대므로 실제 MySQL과 쿠폰 전용 Redis에서 확인
 * Redis를 멈추는 테스트가 있어 자기 Redis 컨테이너 사용
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@MockElasticsearchAndS3
class CouponIssueSavingIntegrationTest extends ContainerContextTest {

	private static final long COUPON = 1L;
	private static final long OTHER_COUPON = 2L;
	private static final int MEMBERS = 600;
	private static final long MISSING_MEMBER = 999_999L;
	private static final Instant ISSUED_AT = Instant.parse("2026-12-23T01:00:00.123456Z");
	private static final CouponRedisContainer REDIS_CONTAINER = new CouponRedisContainer();
	private static final CouponRedisFixture REDIS;

	static {
		REDIS_CONTAINER.start();
		REDIS = new CouponRedisFixture(REDIS_CONTAINER);
	}

	@Autowired
	private CouponIssueSavingService savingService;
	@Autowired
	private CouponQueryService queryService;
	@Autowired
	private CouponIssuanceStore store;
	@Autowired
	private JdbcTemplate jdbc;
	@MockitoSpyBean
	private CouponIssueMetricRecorder metricRecorder;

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
		jdbc.update("DELETE FROM coupon_saved_count");
		jdbc.update("DELETE FROM member_coupon");
		jdbc.update("DELETE FROM coupon");
		jdbc.update("DELETE FROM member");
		jdbc.batchUpdate("""
			INSERT INTO member (id, nickname, status, role, updated_at, email, password, created_at)
			VALUES (?, '회원', 'ACTIVE', 'MEMBER', NOW(6), CONCAT(UUID(), '@test.invalid'), 'synthetic', NOW(6))
			""", IntStream.rangeClosed(1, MEMBERS).mapToObj(id -> new Object[] {id}).toList());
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
			REDIS.createCampaign(couponId, 1000, REDIS.time().minus(Duration.ofHours(1)),
				REDIS.time().plus(Duration.ofHours(1)));
		}
	}

	@Test
	@DisplayName("확정된 발급을 번호와 확정 시각까지 저장하고 Redis에 저장됨으로 표시한다")
	void savesConfirmedIssuesAndMarksRedis() {
		CouponIssueId first = confirm(COUPON, 1);
		CouponIssueId second = confirm(OTHER_COUPON, 1);

		assertThat(savingService.save(List.of(first, second))).isEmpty();

		assertThat(savedIssues()).containsExactlyInAnyOrder(first, second);
		assertThat(savedCount(COUPON)).isEqualTo(1);
		assertThat(savedCount(OTHER_COUPON)).isEqualTo(1);
		assertMarkedSaved(first, second);
	}

	@Test
	@DisplayName("저장된 뒤 같은 발급이 다시 와도 쿠폰은 한 장이고 저장 수와 사용 상태가 그대로다")
	void skipsIssueDeliveredAgainAfterSaving() {
		CouponIssueId issueId = confirm(COUPON, 1);
		savingService.save(List.of(issueId));
		jdbc.update("UPDATE member_coupon SET used = 1, used_at = NOW(6), reservation_id = 42");

		assertThat(savingService.save(List.of(issueId))).isEmpty();

		assertThat(savedIssues()).containsExactly(issueId);
		assertThat(savedCount(COUPON)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT used FROM member_coupon", Boolean.class)).isTrue();
	}

	@Test
	@DisplayName("새로 저장한 발급만 확정부터 저장까지의 시간을 기록하고, 다시 온 발급은 중복으로 센다")
	void recordsSaveDelayOnlyForNewIssues() {
		CouponIssueId first = store.issue(COUPON, 1).issueId().orElseThrow();
		CouponIssueId second = store.issue(COUPON, 2).issueId().orElseThrow();
		savingService.save(List.of(first));
		savingService.save(List.of(first, second, second));

		ArgumentCaptor<Duration> delays = ArgumentCaptor.forClass(Duration.class);
		then(metricRecorder).should(times(2)).recordSaveDelay(delays.capture());
		// 시계가 나노초까지 주는 환경에서는 DB가 마이크로초로 반올림한 만큼 다름
		assertThat(delays.getAllValues()).zipSatisfy(savedDelays(1, 2),
			(recorded, saved) -> assertThat(recorded).isCloseTo(saved, Duration.of(1, ChronoUnit.MICROS)));
		then(metricRecorder).should().recordDuplicateDeliveries(2);
	}

	@Test
	@DisplayName("한 묶음에 같은 발급이 두 번 있어도 한 장만 저장하고 저장할 수 없는 발급으로 보지 않는다")
	void savesOnceWhenBatchHasTheSameIssueTwice() throws SQLException {
		CouponIssueId issueId = confirm(COUPON, 1);
		CouponIssueId other = confirm(COUPON, 2);
		InsertStatistics before = memberCouponInserts();

		assertThat(savingService.save(List.of(issueId, other, issueId))).isEmpty();

		// 사본이 유일 키에 걸려 한 건씩 다시 저장하지 않음
		assertThat(memberCouponInserts().statements() - before.statements()).isEqualTo(1);

		assertThat(savedIssues()).containsExactlyInAnyOrder(issueId, other);
		assertThat(savedCount(COUPON)).isEqualTo(2);
	}

	@Test
	@DisplayName("같은 발급이 동시에 두 번 와도 한 장만 저장하고 저장할 수 없는 발급으로 보지 않는다")
	void savesOnceWhenDeliveredConcurrently() throws Exception {
		List<List<CouponIssueId>> deliveries = new ArrayList<>();
		for (long member = 1; member <= 50; member++) {
			CouponIssueId issueId = confirm(COUPON, member);
			deliveries.add(List.of(issueId));
		}

		for (List<CouponIssueId> delivery : deliveries) {
			assertThat(saveConcurrently(List.of(delivery, delivery))).containsOnly(Optional.empty());
		}

		assertThat(savedIssues()).hasSize(50);
		assertThat(savedCount(COUPON)).isEqualTo(50);
	}

	@Test
	@DisplayName("500건 묶음은 INSERT 한 문장으로 저장한다")
	void savesFiveHundredIssuesWithOneInsert() throws SQLException {
		List<CouponIssueId> issueIds = LongStream.rangeClosed(1, 500).mapToObj(id -> confirm(COUPON, id)).toList();
		InsertStatistics before = memberCouponInserts();

		assertThat(savingService.save(issueIds)).isEmpty();

		InsertStatistics after = memberCouponInserts();
		assertThat(after.statements() - before.statements()).isEqualTo(1);
		assertThat(after.rows() - before.rows()).isEqualTo(500);
		assertThat(savedCount(COUPON)).isEqualTo(500);
		assertThat(REDIS.waiting("pending")).isEmpty();
	}

	@Test
	@DisplayName("소비자 셋이 같은 두 캠페인을 함께 저장해도 저장 수가 맞는다")
	void keepsSavedCountsWithThreeConsumers() throws Exception {
		List<List<CouponIssueId>> batches = new ArrayList<>();
		for (int batch = 0; batch < 30; batch++) {
			List<CouponIssueId> issueIds = new ArrayList<>();
			for (int index = 1; index <= 20; index++) {
				long member = batch * 20L + index;
				issueIds.add(confirm(COUPON, member));
				issueIds.add(confirm(OTHER_COUPON, member));
			}
			batches.add(issueIds);
		}

		assertThat(saveConcurrently(batches)).containsOnly(Optional.empty());

		assertThat(savedIssues()).hasSize(1200);
		assertThat(savedCount(COUPON)).isEqualTo(600);
		assertThat(savedCount(OTHER_COUPON)).isEqualTo(600);
	}

	@Test
	@DisplayName("커밋한 뒤 Redis 표시가 실패해도 저장은 끝나고, 다시 전달되면 저장됨으로 표시한다")
	void marksRedisOnRedeliveryAfterMarkingFailed() {
		CouponIssueId issueId = confirm(COUPON, 1);
		REDIS_CONTAINER.killRedis();
		try {
			assertThat(savingService.save(List.of(issueId))).isEmpty();
			assertThat(savedIssues()).containsExactly(issueId);
		} finally {
			REDIS_CONTAINER.startRedis();
		}
		// Redis가 막 살아난 동안에는 끊긴 연결의 첫 명령이 실패
		Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(
			() -> assertThat(REDIS.waiting("pending")).containsExactly(issueId.toValue()));

		Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(() -> {
			assertThat(savingService.save(List.of(issueId))).isEmpty();
			assertMarkedSaved(issueId);
		});
		assertThat(savedCount(COUPON)).isEqualTo(1);
	}

	@ParameterizedTest
	@EnumSource(value = CouponIssueQuarantineStatus.class, names = {"QUARANTINED", "CANCELING", "CANCELED"})
	@DisplayName("격리됐거나 취소 중이거나 취소된 발급의 뒤늦은 메시지는 저장하지 않고 저장 대기에서만 지운다")
	void doesNotSaveQuarantinedOrCanceledIssues(CouponIssueQuarantineStatus status) {
		CouponIssueId closed = confirm(COUPON, 1);
		CouponIssueId normal = confirm(COUPON, 2);
		insertQuarantine(closed, status);

		assertThat(savingService.save(List.of(closed, normal))).isEmpty();

		assertThat(savedIssues()).containsExactly(normal);
		assertThat(quarantineStatus(closed)).isEqualTo(status);
		assertThat(REDIS.waiting("pending")).isEmpty();
		assertThat(REDIS.waiting("publish-due")).isEmpty();
	}

	@Test
	@DisplayName("이미 격리된 발급을 저장 대기에서 지우지 못하면 실패로 알리고, 다시 부르면 지운다")
	void failsUntilQuarantinedIssueStopsWaiting() {
		CouponIssueId quarantined = confirm(COUPON, 1);
		insertQuarantine(quarantined, CouponIssueQuarantineStatus.QUARANTINED);
		REDIS_CONTAINER.killRedis();
		try {
			assertThatThrownBy(() -> savingService.save(List.of(quarantined)))
				.isInstanceOf(CouponRedisRejectedException.class);
		} finally {
			REDIS_CONTAINER.startRedis();
		}

		Awaitility.await().atMost(Duration.ofSeconds(10)).ignoreExceptions().untilAsserted(() -> {
			assertThat(savingService.save(List.of(quarantined))).isEmpty();
			assertThat(REDIS.waiting("pending")).isEmpty();
		});
		assertThat(savedIssues()).isEmpty();
	}

	@Test
	@DisplayName("다시 저장을 기다리던 격리 발급은 저장하고 격리 기록도 저장됨으로 바꾼다")
	void savesRetryingIssueAndClosesItsQuarantine() {
		CouponIssueId issueId = confirm(COUPON, 1);
		insertQuarantine(issueId, CouponIssueQuarantineStatus.RETRYING);

		assertThat(savingService.save(List.of(issueId))).isEmpty();

		assertThat(savedIssues()).containsExactly(issueId);
		assertThat(quarantineStatus(issueId)).isEqualTo(CouponIssueQuarantineStatus.SAVED);
	}

	@Test
	@DisplayName("같은 회원이 취소 뒤 다시 받은 발급은 옛 발급의 취소 기록에 막히지 않는다")
	void savesNewIssueOfMemberWhoseOldIssueWasCanceled() {
		CouponIssueId old = new CouponIssueId(COUPON, 1, 9, ISSUED_AT);
		insertQuarantine(old, CouponIssueQuarantineStatus.CANCELED);
		CouponIssueId reissued = confirm(COUPON, 1);

		assertThat(savingService.save(List.of(old, reissued))).isEmpty();

		assertThat(savedIssues()).containsExactly(reissued);
	}

	@Test
	@DisplayName("저장되기 전에 회원이 탈퇴하고 발급 기간이 끝나도 저장한다")
	void savesIssueAfterMemberLeftAndCampaignEnded() {
		CouponIssueId issueId = confirm(COUPON, 1);
		jdbc.update("UPDATE member SET status = 'DELETED' WHERE id = 1");
		jdbc.update("UPDATE coupon SET issue_end_at = NOW(6) - INTERVAL 1 SECOND, is_active = 0 WHERE id = ?", COUPON);

		assertThat(savingService.save(List.of(issueId))).isEmpty();

		assertThat(savedIssues()).containsExactly(issueId);
		assertMarkedSaved(issueId);
	}

	@Test
	@DisplayName("쿠폰함에는 확정한 순서가 아니라 저장된 순서의 역순으로 나온다")
	void ordersOwnedCouponsBySavedTime() {
		CouponIssueId confirmedFirst = confirm(COUPON, 1);
		CouponIssueId confirmedLater = confirm(OTHER_COUPON, 1);

		savingService.save(List.of(confirmedLater));
		savingService.save(List.of(confirmedFirst));

		assertThat(queryService.getMyCoupons(1L, new CursorRequest.CursorPageRequest(20, null, null), null).coupons())
			.extracting(MemberCouponProjection::couponId)
			.containsExactly(COUPON, OTHER_COUPON);
	}

	@Test
	@DisplayName("없는 회원의 발급이 가운데 있으면 앞은 저장하고 그 발급을 원인과 함께 돌려주며, 뒤는 다시 부르면 저장한다")
	void findsIssueOfMissingMemberInBatch() {
		CouponIssueId before = confirm(COUPON, 1);
		CouponIssueId missing = confirm(COUPON, MISSING_MEMBER);
		CouponIssueId after = confirm(COUPON, 2);

		assertThat(savingService.save(List.of(before, missing, after)))
			.contains(new UnsavableCouponIssue(missing, CouponIssueQuarantineCause.MEMBER_NOT_FOUND));
		assertThat(savedIssues()).containsExactly(before);
		assertMarkedSavedOnly(before);

		assertThat(savingService.save(List.of(after))).isEmpty();
		assertThat(savedIssues()).containsExactlyInAnyOrder(before, after);
		assertThat(savedCount(COUPON)).isEqualTo(2);
	}

	@Test
	@DisplayName("다른 회원이 이미 쓴 번호의 발급은 번호 충돌이고 먼저 저장된 쿠폰은 그대로다")
	void findsIssueWithNumberOfAnotherMember() {
		CouponIssueId first = confirm(COUPON, 1);
		savingService.save(List.of(first));
		CouponIssueId conflicted = new CouponIssueId(COUPON, 2, first.issueNumber(), ISSUED_AT);

		assertThat(savingService.save(List.of(conflicted)))
			.contains(new UnsavableCouponIssue(conflicted, CouponIssueQuarantineCause.NUMBER_CONFLICT));

		assertThat(savedIssues()).containsExactly(first);
		assertThat(savedCount(COUPON)).isEqualTo(1);
	}

	@Test
	@DisplayName("없는 캠페인과 총수량을 넘는 번호는 골라내고 같은 묶음의 나머지는 앞뒤 모두 저장한다")
	void picksOutMissingCampaignAndNumberOverTotal() {
		CouponIssueId before = confirm(COUPON, 1);
		CouponIssueId overTotal = new CouponIssueId(COUPON, 2, 1001, ISSUED_AT);
		CouponIssueId missingCampaign = new CouponIssueId(777, 3, 1, ISSUED_AT);
		CouponIssueId last = new CouponIssueId(COUPON, 4, 1000, ISSUED_AT);

		assertThat(savingService.save(List.of(before, overTotal, missingCampaign, last)))
			.contains(new UnsavableCouponIssue(overTotal, CouponIssueQuarantineCause.OVER_TOTAL_QUANTITY));
		assertThat(savedIssues()).containsExactlyInAnyOrder(before, last);

		assertThat(savingService.save(List.of(missingCampaign, last)))
			.contains(new UnsavableCouponIssue(missingCampaign, CouponIssueQuarantineCause.COUPON_NOT_FOUND));
		assertThat(savedCount(COUPON)).isEqualTo(2);
	}

	/** DB에 저장된 값으로 계산한 확정부터 저장까지의 시간 */
	private List<Duration> savedDelays(long... memberIds) {
		return Arrays.stream(memberIds)
			.mapToObj(memberId -> jdbc.queryForObject(
				"SELECT TIMESTAMPDIFF(MICROSECOND, issued_at, created_at) FROM member_coupon WHERE member_id = ?",
				Long.class, memberId))
			.map(micros -> Duration.of(micros, ChronoUnit.MICROS)).toList();
	}

	private CouponIssueId confirm(long couponId, long memberId) {
		return store.issue(couponId, memberId).issueId().orElseThrow();
	}

	private List<Optional<UnsavableCouponIssue>> saveConcurrently(List<List<CouponIssueId>> batches)
		throws Exception {
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService consumers = Executors.newFixedThreadPool(3)) {
			List<Future<Optional<UnsavableCouponIssue>>> saves = batches.stream()
				.map(batch -> consumers.submit(() -> {
					start.await();
					return savingService.save(batch);
				}))
				.toList();
			start.countDown();
			List<Optional<UnsavableCouponIssue>> results = new ArrayList<>();
			for (Future<Optional<UnsavableCouponIssue>> save : saves) {
				results.add(save.get(30, TimeUnit.SECONDS));
			}
			return results;
		}
	}

	private List<CouponIssueId> savedIssues() {
		return jdbc.query("SELECT coupon_id, member_id, issue_number, issued_at FROM member_coupon",
			(row, index) -> new CouponIssueId(row.getLong(1), row.getLong(2), row.getInt(3),
				row.getTimestamp(4).toInstant()));
	}

	private int savedCount(long couponId) {
		return jdbc.queryForObject("SELECT saved_count FROM coupon_saved_count WHERE coupon_id = ?", Integer.class,
			couponId);
	}

	private void assertMarkedSaved(CouponIssueId... issueIds) {
		for (CouponIssueId issueId : issueIds) {
			assertThat(store.find(issueId.couponId(), issueId.memberId())).isEqualTo(CouponIssueLookup.SAVED);
			assertThat(REDIS.waiting("pending")).doesNotContain(issueId.toValue());
			assertThat(REDIS.waiting("publish-due")).doesNotContain(issueId.toValue());
			assertThat(REDIS.campaign(issueId.couponId())).containsEntry("unsaved", "0");
		}
	}

	private void assertMarkedSavedOnly(CouponIssueId issueId) {
		assertThat(store.find(issueId.couponId(), issueId.memberId())).isEqualTo(CouponIssueLookup.SAVED);
		assertThat(REDIS.waiting("pending")).isNotEmpty().doesNotContain(issueId.toValue());
	}

	private void insertQuarantine(CouponIssueId issueId, CouponIssueQuarantineStatus status) {
		jdbc.update("""
			INSERT INTO coupon_issue_quarantine (coupon_id, member_id, issue_number, issued_at, cause, status,
			quarantined_at) VALUES (?, ?, ?, ?, 'MEMBER_NOT_FOUND', ?, NOW(6))
			""", issueId.couponId(), issueId.memberId(), issueId.issueNumber(),
			Timestamp.from(issueId.issuedAt()), status.name());
	}

	private CouponIssueQuarantineStatus quarantineStatus(CouponIssueId issueId) {
		return CouponIssueQuarantineStatus.valueOf(jdbc.queryForObject(
			"SELECT status FROM coupon_issue_quarantine WHERE member_id = ? AND coupon_id = ?", String.class,
			issueId.memberId(), issueId.couponId()));
	}

	/**
	 * MySQL이 실제로 받은 member_coupon INSERT 문장 수와 행 수, 앱 계정에는 권한이 없어 root로 조회
	 */
	private InsertStatistics memberCouponInserts() throws SQLException {
		try (Connection connection = DriverManager.getConnection(SharedContainers.MYSQL.getJdbcUrl(), "root",
			SharedContainers.MYSQL.getPassword());
			Statement statement = connection.createStatement();
			ResultSet result = statement.executeQuery("""
				SELECT COALESCE(SUM(COUNT_STAR), 0), COALESCE(SUM(SUM_ROWS_AFFECTED), 0)
				FROM performance_schema.events_statements_summary_by_digest
				WHERE DIGEST_TEXT LIKE 'INSERT INTO `member_coupon`%'
				""")) {
			result.next();
			return new InsertStatistics(result.getLong(1), result.getLong(2));
		}
	}

	private record InsertStatistics(long statements, long rows) {
	}
}
