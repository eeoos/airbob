package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
import kr.kro.airbob.core.domain.coupon.CouponUsageManager;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;

/**
 * 저장되기 전의 상태를 만들 수 있게, 브로커가 발행을 받는 것까지만 하고 저장은 테스트가 부름
 */
@DisplayName("쿠폰 발급 명세의 HTTP·MySQL·Redis 계약")
class CouponIssueApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final long RESERVATION_ID = 100L;
	private static final long ORIGINAL_AMOUNT = 100_000L;

	@Autowired
	private CouponIssueQuarantineService quarantineService;
	@Autowired
	private CouponUsageManager usage;
	@Autowired
	private DataSource dataSource;
	@Value("${spring.datasource.hikari.maximum-pool-size}")
	private int poolSize;

	@BeforeEach
	void delaySaving() {
		acknowledgeWithoutSaving();
	}

	@Nested
	@DisplayName("확정과 저장")
	class ConfirmTest {

		@Test
		@DisplayName("저장되기 전에 201로 답하고, 쿠폰함에는 저장된 뒤 한 장 나온다")
		void answersIssuedBeforeSaving() {
			long couponId = createOpen(campaign());

			Response response = issue(MEMBER, couponId);

			assertThat(response.status()).isEqualTo(201);
			assertThat(response.body().get("result").asString()).isEqualTo("SUCCESS");
			assertThat(response.data().isNull()).isTrue();
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).isEmpty();
			saveWaiting();
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@Test
		@Timeout(20)
		@DisplayName("데이터베이스 연결을 하나도 얻을 수 없어도 발급·중복·매진과 꺼진 이벤트의 요청에 답한다")
		void answersWithoutDatabase() throws Exception {
			long suspended = createPrepared(campaign());
			turnOffPromotionOf(suspended);
			long couponId = createOpen(campaign().put("total_quantity", 1));
			List<Connection> borrowed = new ArrayList<>();
			try {
				for (int count = 0; count < poolSize; count++) {
					borrowed.add(dataSource.getConnection());
				}

				assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
				assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
				assertThat(issue(OTHER, couponId).outcome()).isEqualTo("409/CP002");
				assertThat(issue(MEMBER, suspended).outcome()).isEqualTo("404/CP001");
			} finally {
				for (Connection connection : borrowed) {
					connection.close();
				}
			}
		}

		@Test
		@DisplayName("저장되기 전에 매진되고 발급 기간이 끝나고 회원이 탈퇴해도 남은 세션의 쿠폰함에 한 장 나온다")
		void savesIssueAfterCampaignAndMemberChanged() {
			long couponId = createOpen(campaign().put("total_quantity", 1));
			moveTo(ISSUE_END.minus(1, ChronoUnit.MICROS));
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			assertThat(issue(OTHER, couponId).outcome()).isEqualTo("409/CP002");
			moveTo(ISSUE_END);
			jdbc.update("UPDATE member SET status = 'DELETED' WHERE id = ?", MEMBER);

			saveWaiting();

			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM coupon_issue_quarantine", Integer.class)).isZero();
		}

		@Test
		@DisplayName("확정된 뒤 저장되기 전에 바뀐 이름과 사용 종료가 쿠폰함에 보인다")
		void showsSettingsChangedBeforeSaving() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			String usableUntil = "2027-02-28T00:00:00Z";
			assertThat(update(couponId, "{\"name\":\"새 이름\",\"usable_until\":\"" + usableUntil + "\"}").outcome())
				.isEqualTo("200/");

			saveWaiting();

			assertThat(owned(MEMBER, couponId).get("name").asString()).isEqualTo("새 이름");
			assertThat(owned(MEMBER, couponId).get("usable_until").asString()).isEqualTo(usableUntil);
		}

		@Test
		@DisplayName("캠페인 수정이 쿠폰 행을 잡고 있는 동안에도 201로 답한다")
		void issuesWhileCampaignIsBeingRenamed() throws Exception {
			long couponId = createOpen(campaign());
			try (Connection change = dataSource.getConnection()) {
				change.setAutoCommit(false);
				change.createStatement().executeUpdate("UPDATE coupon SET name = '새 이름' WHERE id = " + couponId);

				assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

				change.rollback();
			}
		}
	}

	@Nested
	@DisplayName("재고와 중복")
	class StockTest {

		@Test
		@DisplayName("총수량 100에 150명이 동시에 요청하면 100명은 201, 50명은 409(CP002)이고 저장된 쿠폰은 100장이다")
		void neverIssuesMoreThanTotalQuantity() {
			long couponId = createOpen(campaign().put("total_quantity", 100));

			List<String> outcomes = issueTogether(couponId, insertMembers(150));

			assertThat(Collections.frequency(outcomes, "201/")).isEqualTo(100);
			assertThat(Collections.frequency(outcomes, "409/CP002")).isEqualTo(50);
			saveWaiting();
			assertThat(savedCount(couponId)).isEqualTo(100);
		}

		@Test
		@DisplayName("같은 회원이 동시에 여러 번 요청하면 하나만 201, 나머지는 409(CP003)이고 쿠폰은 한 장이다")
		void issuesOnceForConcurrentRequestsOfOneMember() {
			long couponId = createOpen(campaign());

			List<String> outcomes = issueTogether(couponId, Collections.nCopies(8, MEMBER));

			assertThat(outcomes).containsOnlyOnce("201/");
			assertThat(Collections.frequency(outcomes, "409/CP003")).isEqualTo(7);
			saveWaiting();
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("이미 받은 회원은 저장되기 전에도 뒤에도 409(CP003)이고, 거절된 요청은 재고를 쓰지 않는다")
		void rejectsRepeatedRequest(boolean saved) {
			long couponId = createOpen(campaign().put("total_quantity", 2));
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			if (saved) {
				saveWaiting();
			}

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");

			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
			saveWaiting();
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@Test
		@DisplayName("발급이 격리된 회원은 409(CP003)이고, 쿠폰함에는 저장된 다른 쿠폰만 나온다")
		void rejectsMemberWithQuarantinedIssue() {
			long saved = createPrepared(campaign());
			long quarantined = createOpen(campaign());
			assertThat(issue(MEMBER, saved).status()).isEqualTo(201);
			saveWaiting();
			assertThat(issue(MEMBER, quarantined).status()).isEqualTo(201);
			quarantine(waitingIssue(MEMBER));

			assertThat(issue(MEMBER, quarantined).outcome()).isEqualTo("409/CP003");

			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(saved);
		}

		@Test
		@DisplayName("마지막 쿠폰을 예약에 썼다가 복원해도 받은 회원은 409(CP003), 다른 회원은 409(CP002)이고 이벤트 상세는 SOLD_OUT 그대로다")
		void keepsStockAfterCouponIsRestored() {
			long couponId = createOpen(campaign().put("total_quantity", 1));
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			usage.use(MEMBER, couponId, RESERVATION_ID, ORIGINAL_AMOUNT);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
			usage.restore(RESERVATION_ID);

			assertThat(issue(OTHER, couponId).outcome()).isEqualTo("409/CP002");
			assertThat(todayCoupon(promotionOf(couponId)).get("issuance_status").asString()).isEqualTo("SOLD_OUT");
		}

		@Test
		@DisplayName("마지막 한 장까지 201이고, 저장되기 전이라 이벤트 상세가 OPEN이어도 받은 회원은 409(CP003), 나머지는 409(CP002)다")
		void issuesTheLastOne() {
			long couponId = createOpen(campaign().put("total_quantity", 100));
			assertThat(insertMembers(99).stream().map(memberId -> issue(memberId, couponId).outcome()))
				.containsOnly("201/");

			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

			assertThat(todayCoupon(promotionOf(couponId)).get("issuance_status").asString()).isEqualTo("OPEN");
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
			assertThat(issue(OTHER, couponId).outcome()).isEqualTo("409/CP002");
		}
	}

	@Nested
	@DisplayName("발급 기간과 없는 캠페인")
	class PeriodTest {

		@ParameterizedTest
		@CsvSource({"2027-01-04T23:59:59.999999Z, 409/CP005", "2027-01-05T00:00:00Z, 201/",
			"2027-01-05T14:59:58.999999Z, 201/", "2027-01-05T14:59:59Z, 404/CP001"})
		@DisplayName("발급 시작 정각부터 종료 1마이크로초 전까지만 발급하고, 그 전은 409(CP005), 종료 정각부터는 404(CP001)다")
		void issuesOnlyDuringIssuancePeriod(Instant now, String outcome) {
			long couponId = createPrepared(campaign());
			moveTo(now);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo(outcome);

			saveWaiting();
			assertThat(savedCount(couponId)).isEqualTo("201/".equals(outcome) ? 1 : 0);
		}

		@Test
		@DisplayName("끝난 캠페인은 이미 받은 회원에게도 404(CP001)이고 쿠폰은 한 장 그대로다")
		void hidesEndedCampaignFromOwner() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			moveTo(ISSUE_END);

			assertThat(issue(MEMBER, couponId).body()).isEqualTo(issue(MEMBER, MISSING_COUPON_ID).body());

			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@ParameterizedTest
		@ValueSource(strings = {"2027-01-01T00:00:00Z", "2027-01-05T03:00:00Z", "2027-01-05T14:59:59Z"})
		@DisplayName("비활성이거나 재고를 준비하지 않은 캠페인은 회원과 관리자 모두에게 없는 캠페인과 같은 404(CP001)다")
		void hidesInactiveAndUnpreparedCampaign(Instant now) {
			long unprepared = create(campaign());
			long inactive = createPrepared(campaign());
			jdbc.update("UPDATE coupon SET is_active = false WHERE id = ?", inactive);
			redis().deleteCampaign(inactive);
			moveTo(now);
			Response missing = issue(MEMBER, MISSING_COUPON_ID);

			assertThat(missing.outcome()).isEqualTo("404/CP001");
			assertThat(List.of(issue(MEMBER, unprepared), issue(ADMIN, unprepared), issue(MEMBER, inactive),
				issue(ADMIN, inactive), issue(MEMBER, 0))).containsOnly(missing);
			assertThat(redis().stops()).isEmpty();
		}

		@Test
		@DisplayName("꺼진 이벤트의 캠페인은 시작 전이든 발급 중이든, 이미 받은 회원에게도 없는 캠페인과 같은 404(CP001)다")
		void hidesCampaignOfInactivePromotion() {
			long upcoming = createPrepared(campaign().put("issue_start_time", "13:00"));
			long open = createOpen(campaign());
			assertThat(issue(MEMBER, open).status()).isEqualTo(201);
			turnOffPromotionOf(upcoming);
			turnOffPromotionOf(open);
			Response missing = issue(MEMBER, MISSING_COUPON_ID);

			assertThat(missing.outcome()).isEqualTo("404/CP001");
			assertThat(List.of(issue(MEMBER, upcoming), issue(OTHER, upcoming), issue(MEMBER, open),
				issue(OTHER, open))).containsOnly(missing);
		}

		@Test
		@DisplayName("설정을 바꾸느라 닫힌 시작 전 캠페인은 503(CP012)이 아니라 409(CP005)다")
		void answersNotStartedWhileClosed() {
			long couponId = createPrepared(campaign());
			redis().closeCampaign(couponId);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP005");
		}

		@Test
		@DisplayName("설정을 바꾸느라 닫힌 캠페인도 시작된 뒤에는 이미 받은 회원 409(CP003), 받지 않은 회원 503(CP012)이다")
		void answersStoppedWhileClosedAfterStart() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			redis().closeCampaign(couponId);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("409/CP003");
			assertThat(issue(OTHER, couponId).outcome()).isEqualTo("503/CP012");
		}
	}

	@Nested
	@DisplayName("발급 중단")
	class StopTest {

		@Test
		@DisplayName("저장되지 않은 가장 오래된 발급이 정확히 30초면 201이고, 넘으면 503(CP012)이다")
		void stopsWhenSavingIsDelayedOverThirtySeconds() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			List<Long> members = insertMembers(2);

			moveTo(DURING_ISSUE.plusSeconds(30));
			assertThat(issue(members.get(0), couponId).status()).isEqualTo(201);
			moveTo(DURING_ISSUE.plusSeconds(30).plus(1, ChronoUnit.MICROS));
			assertThat(issue(members.get(1), couponId).outcome()).isEqualTo("503/CP012");
		}

		@ParameterizedTest
		@ValueSource(booleans = {false, true})
		@DisplayName("30초를 넘긴 발급이 저장되거나 격리되면, 더 새로운 발급이 저장되기 전이어도 저절로 201이다")
		void reopensWhenOldestIssueIsSettled(boolean quarantined) {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			moveTo(DURING_ISSUE.plusSeconds(26));
			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
			moveTo(DURING_ISSUE.plusSeconds(31));
			long newMember = insertMembers(1).getFirst();
			assertThat(issue(newMember, couponId).outcome()).isEqualTo("503/CP012");

			if (quarantined) {
				quarantine(waitingIssue(MEMBER));
			} else {
				saveWaiting(MEMBER);
			}

			assertThat(waitingIssue(OTHER).memberId()).isEqualTo(OTHER);
			assertThat(issue(newMember, couponId).status()).isEqualTo(201);
		}

		@Test
		@DisplayName("오래전에 격리된 발급만 남아 있으면 멈추지 않고 201이다")
		void ignoresOldQuarantinedIssue() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			quarantine(waitingIssue(MEMBER));

			moveTo(ISSUE_END.minusSeconds(1));

			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
		}

		@Test
		@DisplayName("저장이 밀려 멈춘 동안에도 매진·중복은 409(CP002·CP003), 없는 캠페인은 404(CP001), 시작 전은 409(CP005)다")
		void keepsSettledAnswersWhileStopped() {
			long upcoming = createPrepared(campaign().put("issue_start_time", "13:00"));
			long soldOut = createOpen(campaign().put("total_quantity", 1));
			assertThat(issue(MEMBER, soldOut).status()).isEqualTo(201);
			moveTo(DURING_ISSUE.plusSeconds(31));

			assertThat(issue(OTHER, soldOut).outcome()).isEqualTo("409/CP002");
			assertThat(issue(MEMBER, soldOut).outcome()).isEqualTo("409/CP003");
			assertThat(issue(OTHER, MISSING_COUPON_ID).outcome()).isEqualTo("404/CP001");
			assertThat(issue(OTHER, upcoming).outcome()).isEqualTo("409/CP005");
		}

		@Test
		@DisplayName("발급 기간 안인 캠페인의 발급 정보가 없으면 그 캠페인만 503(CP012)이고 멈춘 원인이 기록된다")
		void stopsCampaignWithoutIssuanceInformation() {
			long missing = createPrepared(campaign());
			long healthy = createOpen(campaign());
			redis().deleteCampaign(missing);

			assertThat(issue(MEMBER, missing).outcome()).isEqualTo("503/CP012");

			assertThat(redis().stops()).containsOnlyKeys("CAMPAIGN_RECORDS_MISSING:" + missing);
			assertThat(issue(MEMBER, healthy).status()).isEqualTo(201);
		}

		@ParameterizedTest
		@ValueSource(strings = {"2027-01-01T00:00:00Z", "2027-01-05T03:00:00Z"})
		@DisplayName("꺼진 이벤트의 캠페인은 발급 정보가 없어도 503(CP012)이나 409(CP005)가 아니라 404(CP001)이고, 멈춘 원인을 기록하지 않는다")
		void hidesCampaignOfInactivePromotionWithoutIssuanceInformation(Instant now) {
			long couponId = createPrepared(campaign());
			turnOffPromotionOf(couponId);
			redis().deleteCampaign(couponId);
			moveTo(now);

			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");

			assertThat(redis().stops()).isEmpty();
		}

		@Test
		@DisplayName("발급 기록을 통째로 잃으면 받은 회원, 매진된 캠페인, 재고가 남은 캠페인 모두 503(CP012)이다")
		void stopsEveryCampaignAfterLosingRecords() {
			long open = createPrepared(campaign());
			long soldOut = createOpen(campaign().put("total_quantity", 1));
			assertThat(issue(MEMBER, open).status()).isEqualTo(201);
			assertThat(issue(OTHER, soldOut).status()).isEqualTo(201);
			saveWaiting();
			redis().clear();
			moveTo(DURING_ISSUE);

			assertThat(List.of(issue(MEMBER, open), issue(OTHER, open), issue(MEMBER, soldOut)))
				.extracting(Response::outcome).containsOnly("503/CP012");
			assertThat(redis().stops()).containsOnlyKeys("RECORDS_LOST");
		}
	}

	@Nested
	@DisplayName("요청한 회원")
	class RequesterTest {

		@Test
		@DisplayName("본문과 쿼리에 다른 회원의 ID를 넣어도 세션 회원에게만 발급한다")
		void ignoresMemberIdInRequest() {
			long couponId = createOpen(campaign());

			Response response = call(MEMBER, json(
				MockMvcRequestBuilders.post(COUPONS + "/{id}/issue?member_id={other}&memberId={other}", couponId,
					OTHER, OTHER),
				"{\"member_id\":" + OTHER + "}"));

			assertThat(response.status()).isEqualTo(201);
			saveWaiting();
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
			assertThat(ids(getMyCoupons(OTHER, ""), "coupon_id")).isEmpty();
		}

		@Test
		@DisplayName("ADMIN도 발급 시작 전에는 409(CP005)다")
		void rejectsAdminBeforeStart() {
			long couponId = createPrepared(campaign());

			assertThat(issue(ADMIN, couponId).outcome()).isEqualTo("409/CP005");
		}

		@Test
		@DisplayName("로그인하지 않으면 없는 캠페인이어도 404보다 먼저 401(M004)이다")
		void rejectsAnonymousBeforeExistence() {
			assertThat(call(null, MockMvcRequestBuilders.post(COUPONS + "/{id}/issue", MISSING_COUPON_ID)).outcome())
				.isEqualTo("401/M004");
		}
	}

	/** 회원마다 한 스레드에서 한꺼번에 보낸 발급 요청의 결과 */
	private List<String> issueTogether(long couponId, List<Long> memberIds) {
		CyclicBarrier start = new CyclicBarrier(memberIds.size());
		List<Callable<String>> requests = memberIds.stream().<Callable<String>>map(memberId -> () -> {
			start.await();
			return issue(memberId, couponId).outcome();
		}).toList();
		try (var executor = Executors.newFixedThreadPool(memberIds.size())) {
			List<Future<String>> futures = executor.invokeAll(requests);
			return IntStream.range(0, futures.size()).mapToObj(index -> futures.get(index).resultNow()).toList();
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(exception);
		}
	}

	private CouponIssueId waitingIssue(long memberId) {
		return redis().waiting("pending").stream().map(CouponIssueId::from)
			.filter(issueId -> issueId.memberId() == memberId).findFirst().orElseThrow();
	}

	private void quarantine(CouponIssueId issueId) {
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.MEMBER_NOT_FOUND,
			new OperatorAlertSourcePosition(CouponIssueConfirmedV1.TOPIC, 0, issueId.memberId()));
	}

	private int savedCount(long couponId) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM member_coupon WHERE coupon_id = ?", Integer.class, couponId);
	}
}
