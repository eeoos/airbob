package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;

import java.sql.Connection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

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
import org.springframework.kafka.KafkaException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.coupon.CouponCampaignCleanupService;
import kr.kro.airbob.core.domain.coupon.CouponIssuanceStopMonitorService;
import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineCause;
import kr.kro.airbob.core.domain.coupon.CouponIssueQuarantineService;
import kr.kro.airbob.core.domain.coupon.CouponUsageManager;
import kr.kro.airbob.core.domain.coupon.messaging.event.CouponIssueConfirmedV1;
import kr.kro.airbob.core.domain.coupon.redis.CouponIssuanceStore;
import kr.kro.airbob.core.domain.coupon.redis.CouponRedisRejectedException;
import kr.kro.airbob.core.domain.operatoralert.event.OperatorAlertSourcePosition;

/**
 * 발급은 브로커가 발행을 받는 것까지만 하고, 저장과 격리는 테스트가 부름
 */
@DisplayName("쿠폰 발급 결과 확인 명세의 HTTP·MySQL·Redis 계약")
class CouponIssueStatusApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	@MockitoSpyBean
	private CouponIssuanceStore store;
	@Autowired
	private CouponIssueQuarantineService quarantineService;
	@Autowired
	private CouponIssuanceStopMonitorService stopMonitorService;
	@Autowired
	private CouponCampaignCleanupService cleanupService;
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
	@DisplayName("발급 기간 안의 캠페인")
	class DuringIssueTest {

		@Test
		@DisplayName("201을 받은 회원은 저장되기 전에 SAVING, 저장된 뒤에 SAVED이고 쿠폰함에도 나온다")
		void answersSavingThenSaved() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
			saveWaiting();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@Test
		@DisplayName("503(CP015)을 받았어도 발급이 확정됐으면 SAVING이고, 저장되면 SAVED다")
		void answersConfirmedIssueAfterUnknownOutcome() {
			long couponId = createOpen(campaign());
			willReturn(CompletableFuture.failedFuture(new KafkaException("no broker"))).given(publisher).publish(any());
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("503/CP015");

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
			saveWaiting();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
		}

		@Test
		@DisplayName("저장됐지만 Redis에 저장됨을 표시하지 못한 동안은 SAVING이고, 저절로 표시되면 SAVED이며 쿠폰은 내내 한 장이다")
		void answersSavingUntilSavedIsMarked() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			willThrow(new CouponRedisRejectedException("no connection", null)).given(store).markSaved(anyList());
			saveWaiting();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);

			willCallRealMethod().given(store).markSaved(anyList());
			moveTo(DURING_ISSUE.plusSeconds(31));
			stopMonitorService.monitor();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@Test
		@DisplayName("받은 적 없는 회원은 다른 회원이 받았고 쿼리에 그 회원의 ID를 넣어도 NOT_ISSUED다")
		void answersOnlyForSessionMember() {
			long couponId = createOpen(campaign());
			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("NOT_ISSUED");
			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
			saveWaiting();

			Response response = call(MEMBER, MockMvcRequestBuilders
				.get(CAMPAIGNS + "/{id}/issue?member_id={other}&memberId={other}", couponId, OTHER, OTHER));

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().get("status").asString()).isEqualTo("NOT_ISSUED");
		}

		@Test
		@DisplayName("예약에 써서 쿠폰함 상태가 USED인 쿠폰도 SAVED다")
		void answersSavedForUsedCoupon() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			usage.use(MEMBER, couponId, 100L, 100_000L);
			assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("USED");

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
		}

		@Test
		@DisplayName("휴면으로 바뀐 회원도 남은 세션으로 확인하면 SAVED다")
		void answersDormantMemberWithRemainingSession() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			jdbc.update("UPDATE member SET status = 'DORMANT' WHERE id = ?", MEMBER);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
		}

		@Test
		@DisplayName("발급이 격리된 회원은 SAVING이다")
		void answersSavingForQuarantinedIssue() {
			long couponId = createOpen(campaign());
			quarantineIssueOf(MEMBER, couponId);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
		}

		@Test
		@Timeout(20)
		@DisplayName("데이터베이스 연결을 하나도 얻을 수 없어도 세 상태 모두 답하고, 설정을 바꾸느라 닫혀 있어도 받은 회원에게는 답한다")
		void answersWithoutDatabase() throws Exception {
			long closed = createPrepared(campaign());
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
			assertThat(issue(MEMBER, closed).status()).isEqualTo(201);
			redis().closeCampaign(closed);
			// 고정한 시각은 연결 없이도 답하므로, 확인 API가 데이터베이스 시각을 읽으면 드러나게 함
			willCallRealMethod().given(couponReader).readDatabaseNow();
			List<Connection> borrowed = new ArrayList<>();
			try {
				for (int count = 0; count < poolSize; count++) {
					borrowed.add(dataSource.getConnection());
				}

				assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
				assertThat(issueStatus(OTHER, couponId)).isEqualTo("SAVING");
				assertThat(issueStatus(ADMIN, couponId)).isEqualTo("NOT_ISSUED");
				assertThat(issueStatus(MEMBER, closed)).isEqualTo("SAVING");
			} finally {
				for (Connection connection : borrowed) {
					connection.close();
				}
			}
		}
	}

	@Nested
	@DisplayName("발급이 끝난 캠페인")
	class AfterEndTest {

		@Test
		@DisplayName("정리된 캠페인도 받은 회원은 SAVED, 받지 않은 회원은 NOT_ISSUED다")
		void answersAfterCampaignIsCleanedUp() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			moveTo(ISSUE_END);
			cleanupService.removeEnded();
			assertThat(redis().campaign(couponId)).isEmpty();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
			assertThat(issueStatus(OTHER, couponId)).isEqualTo("NOT_ISSUED");
		}

		@Test
		@DisplayName("종료 직전에 확정된 발급은 종료 시각이 지나도 저장되기 전까지 SAVING이다")
		void answersSavingForIssueConfirmedJustBeforeEnd() {
			long couponId = createOpen(campaign());
			moveTo(ISSUE_END.minus(1, ChronoUnit.MICROS));
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			moveTo(ISSUE_END);
			cleanupService.removeEnded();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
		}

		@ParameterizedTest
		@CsvSource({"QUARANTINED, SAVING", "RETRYING, SAVING", "CANCELING, SAVING", "CANCELED, NOT_ISSUED"})
		@DisplayName("발급 정보가 사라진 끝난 캠페인은 격리 기록이 처리될 때까지 SAVING이고, 취소가 끝나면 NOT_ISSUED다")
		void answersFromQuarantineRecord(String quarantineStatus, String expected) {
			long couponId = createOpen(campaign());
			quarantineIssueOf(MEMBER, couponId);
			jdbc.update("UPDATE coupon_issue_quarantine SET status = ?", quarantineStatus);
			moveTo(ISSUE_END);
			redis().deleteCampaign(couponId);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo(expected);
			assertThat(issueStatus(OTHER, couponId)).isEqualTo("NOT_ISSUED");
		}
	}

	@Nested
	@DisplayName("이벤트가 꺼진 캠페인")
	class InactivePromotionTest {

		@Test
		@DisplayName("받자마자 이벤트가 꺼져도 저장되기 전에 SAVING, 저장된 뒤에 SAVED이고 쿠폰함에 한 장 나온다")
		void answersSavingThenSavedAfterTurnedOff() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			turnOffPromotionOf(couponId);
			assertThat(issue(MEMBER, couponId).outcome()).isEqualTo("404/CP001");

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVING");
			saveWaiting();

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
			assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		}

		@Test
		@DisplayName("받은 적 없는 회원은 404(CP001)가 아니라 NOT_ISSUED다")
		void answersNotIssuedAfterTurnedOff() {
			long couponId = createOpen(campaign());
			turnOffPromotionOf(couponId);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("NOT_ISSUED");
		}
	}

	@Nested
	@DisplayName("결과를 알 수 없는 경우")
	class UnknownTest {

		@Test
		@DisplayName("발급 기록을 통째로 잃으면 저장된 회원, 저장을 기다리는 회원, 받지 않은 회원 모두 503(CP015)이다")
		void answersUnknownAfterLosingRecords() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
			redis().clear();
			moveTo(DURING_ISSUE);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("503/CP015");
			assertThat(issueStatus(OTHER, couponId)).isEqualTo("503/CP015");
			assertThat(issueStatus(ADMIN, couponId)).isEqualTo("503/CP015");
		}

		@Test
		@DisplayName("끝나지 않은 캠페인의 발급 정보만 없으면 저장된 회원은 SAVED, 나머지는 종료 1마이크로초 전까지 503(CP015)이다")
		void answersUnknownWithoutCampaignInformation() {
			long couponId = createOpen(campaign());
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			saveWaiting();
			redis().deleteCampaign(couponId);
			moveTo(ISSUE_END.minus(1, ChronoUnit.MICROS));

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("SAVED");
			assertThat(issueStatus(OTHER, couponId)).isEqualTo("503/CP015");
			moveTo(ISSUE_END);
			assertThat(issueStatus(OTHER, couponId)).isEqualTo("NOT_ISSUED");
		}
	}

	@Nested
	@DisplayName("숨긴 캠페인과 잘못된 요청")
	class RejectionTest {

		@ParameterizedTest
		@ValueSource(strings = {"2027-01-01T00:00:00Z", "2027-01-05T03:00:00Z", "2027-01-05T14:59:59Z"})
		@DisplayName("비활성이거나 재고를 준비하지 않은 캠페인과 0은 발급 기간과 관계없이 없는 캠페인과 같은 404(CP001)다")
		void hidesInactiveAndUnpreparedCampaign(Instant now) {
			long unprepared = create(campaign());
			long inactive = createPrepared(campaign());
			assertThat(update(inactive, "{\"is_active\":false}").outcome()).isEqualTo("200/");
			moveTo(now);
			Response missing = getIssueStatus(MEMBER, MISSING_COUPON_ID);

			assertThat(missing.outcome()).isEqualTo("404/CP001");
			assertThat(List.of(getIssueStatus(MEMBER, unprepared), getIssueStatus(ADMIN, unprepared),
				getIssueStatus(MEMBER, inactive), getIssueStatus(MEMBER, 0))).containsOnly(missing);
		}

		@Test
		@DisplayName("설정을 바꾸느라 닫힌 캠페인에 기록이 없으면 NOT_ISSUED이고, 이미 비활성으로 저장됐으면 404(CP001)다")
		void checksHiddenCampaignWhileClosed() {
			long couponId = createPrepared(campaign());
			redis().closeCampaign(couponId);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("NOT_ISSUED");
			// 비활성으로 바꾸고 커밋했지만 아직 Redis를 맞추지 못한 상태
			jdbc.update("UPDATE coupon SET is_active = false WHERE id = ?", couponId);

			assertThat(issueStatus(MEMBER, couponId)).isEqualTo("404/CP001");
		}

		@Test
		@DisplayName("로그인하지 않으면 없는 캠페인이어도 404보다 먼저 401(M004)이다")
		void rejectsAnonymousBeforeExistence() {
			assertThat(call(null, MockMvcRequestBuilders.get(CAMPAIGNS + "/{id}/issue", MISSING_COUPON_ID)).outcome())
				.isEqualTo("401/M004");
		}

		@Test
		@DisplayName("캠페인 ID가 숫자가 아니면 400(C004)이고 couponId를 알려 준다")
		void rejectsNonNumericId() {
			Response response = call(MEMBER, MockMvcRequestBuilders.get(CAMPAIGNS + "/abc/issue"));

			assertThat(response.outcome()).isEqualTo("400/C004");
			assertThat(response.errorFields()).containsExactly("couponId");
		}
	}

	/** 발급을 확정한 뒤 저장할 수 없는 발급으로 격리 */
	private void quarantineIssueOf(long memberId, long couponId) {
		assertThat(issue(memberId, couponId).status()).isEqualTo(201);
		CouponIssueId issueId = redis().waiting("pending").stream().map(CouponIssueId::from)
			.filter(waiting -> waiting.memberId() == memberId).findFirst().orElseThrow();
		quarantineService.quarantine(issueId, CouponIssueQuarantineCause.NUMBER_CONFLICT,
			new OperatorAlertSourcePosition(CouponIssueConfirmedV1.TOPIC, 0, memberId));
	}
}
