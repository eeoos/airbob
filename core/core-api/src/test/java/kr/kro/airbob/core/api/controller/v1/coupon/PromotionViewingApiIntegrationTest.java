package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import tools.jackson.databind.JsonNode;

@DisplayName("회원의 이벤트 조회 명세의 HTTP·MySQL 계약")
class PromotionViewingApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final long MISSING_PROMOTION_ID = 999_999L;

	@MockitoSpyBean
	private SessionRedisRepository sessions;
	@Autowired
	private PlatformTransactionManager transactionManager;

	@Nested
	@DisplayName("이벤트 목록")
	class ListTest {

		@Test
		@DisplayName("시작일 전인 이벤트와 오늘 회차가 매진된 이벤트는 나오고, 꺼졌거나 어제 끝난 이벤트는 나오지 않는다")
		void showsActivePromotionsNotEnded() {
			long soldOut = createActivePromotion(promotion());
			long couponId = createPreparedCoupon(soldOut, campaign().put("total_quantity", 1));
			moveTo(DURING_ISSUE);
			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
			long upcoming = createActivePromotion(promotion().put("name", "내일 여는 이벤트").put("description", "내일부터 엽니다.")
				.put("start_date", "2027-01-06").put("end_date", "2027-01-31"));
			createPromotion(promotion());
			createActivePromotion(promotion().put("end_date", "2027-01-04"));

			Response response = viewPromotions(MEMBER);

			assertThat(response.status()).isEqualTo(200);
			assertThat(ids(response, "id")).containsExactly(soldOut, upcoming);
			assertThat(response.data()).isEqualTo(mapper.readTree("""
				{"infos":[
				{"id":%d,"name":"매일 정오 쿠폰","description":null,"image_url":"%s",
				"start_date":"2026-12-25","end_date":"9999-12-31"},
				{"id":%d,"name":"내일 여는 이벤트","description":"내일부터 엽니다.","image_url":"%s",
				"start_date":"2027-01-06","end_date":"2027-01-31"}]}
				""".formatted(soldOut, imageUrl(soldOut), upcoming, imageUrl(upcoming))));
		}

		@Test
		@DisplayName("종료일의 한국 시간 23시 59분 59초까지 나오고 다음 날 0시부터 나오지 않는다")
		void hidesPromotionAfterLastDay() {
			long promotionId = createActivePromotion(promotion().put("end_date", "2026-12-31"));

			moveTo(Instant.parse("2026-12-31T14:59:59Z"));
			assertThat(ids(viewPromotions(MEMBER), "id")).containsExactly(promotionId);

			moveTo(Instant.parse("2026-12-31T15:00:00Z"));
			assertThat(ids(viewPromotions(MEMBER), "id")).isEmpty();
		}

		@Test
		@DisplayName("켜진 이벤트가 없으면 200이고 infos는 빈 목록이다")
		void showsEmptyList() {
			createPromotion(promotion());

			Response response = viewPromotions(MEMBER);

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data()).isEqualTo(mapper.readTree("{\"infos\":[]}"));
		}

		@Test
		@DisplayName("노출 순서가 작은 이벤트가 먼저이고, 같으면 나중에 만든 이벤트가 먼저다")
		void ordersByDisplayOrderThenNewest() {
			long first = createActivePromotion(promotion().put("display_order", 2));
			long second = createActivePromotion(promotion().put("display_order", 1));
			long third = createActivePromotion(promotion().put("display_order", 1));

			assertThat(ids(viewPromotions(MEMBER), "id")).containsExactly(third, second, first);
		}
	}

	@Nested
	@DisplayName("이벤트 상세")
	class DetailTest {

		@Test
		@DisplayName("발급 중이면 이벤트와 총수량이 줄지 않은 오늘 회차가 OPEN으로 나오고, 그 회차의 ID로 발급하면 201이다")
		void showsPromotionWithTodayCoupon() {
			long promotionId = createActivePromotion(promotion().put("description", "매일 100장을 드립니다."));
			long couponId = createPreparedCoupon(promotionId, campaign().put("total_quantity", 100)
				.put("discount_type", "PERCENTAGE").put("discount_value", 10).put("max_discount_amount", 20000)
				.put("min_payment_price", 50000));
			assertThat(update(couponId, "{\"usable_from\":\"2027-01-05T01:00:00Z\"}").status()).isEqualTo(200);
			moveTo(DURING_ISSUE);
			insertMembers(30).forEach(memberId -> assertThat(issue(memberId, couponId).status()).isEqualTo(201));

			Response response = viewPromotion(MEMBER, promotionId);

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data()).isEqualTo(mapper.readTree("""
				{"id":%d,"name":"매일 정오 쿠폰","description":"매일 100장을 드립니다.","image_url":"%s",
				"start_date":"2026-12-25","end_date":"9999-12-31",
				"coupon":{"id":%d,"name":"겨울 여행 할인","discount_type":"PERCENTAGE","discount_value":10,
				"min_payment_price":50000,"max_discount_amount":20000,"issue_start_at":"2027-01-05T00:00:00Z",
				"issue_end_at":"2027-01-05T14:59:59Z","usable_from":"2027-01-05T01:00:00Z",
				"usable_until":"2027-01-31T14:59:59Z","total_quantity":100,"event_date":"2027-01-05",
				"issuance_status":"OPEN"},
				"next_issue_start_at":"2027-01-06T03:00:00Z","server_time":"2027-01-05T03:00:00Z"}
				""".formatted(promotionId, imageUrl(promotionId), couponId)));
			assertThat(issue(MEMBER, response.data().at("/coupon/id").asLong()).status()).isEqualTo(201);
		}

		@Test
		@DisplayName("관리자가 설명을 비우면 목록과 상세의 description은 null이 아니라 빈 문자열이다")
		void showsClearedDescriptionAsEmptyString() {
			long promotionId = createActivePromotion(promotion().put("description", "매일 100장을 드립니다."));

			assertThat(updatePromotion(promotionId, "{\"description\":\"\"}").status()).isEqualTo(200);

			assertThat(List.of(viewPromotions(MEMBER).data().at("/infos/0"), viewPromotion(MEMBER, promotionId).data()))
				.extracting(shown -> shown.get("description").asString(null)).containsOnly("");
		}

		@Test
		@DisplayName("오늘 회차가 없거나 준비되지 않았거나 비활성이면 200이고 coupon은 null이다")
		void hidesCouponThatIsNotOpen() {
			long withoutCoupon = createActivePromotion(promotion());
			long unprepared = createActivePromotion(promotion());
			createCoupon(unprepared, campaign());
			long resting = createActivePromotion(promotion());
			createCoupon(resting, campaign().put("is_active", false));
			long turnedInactive = createActivePromotion(promotion());
			long couponId = createPreparedCoupon(turnedInactive, campaign());
			assertThat(update(couponId, "{\"is_active\":false}").status()).isEqualTo(200);
			moveTo(DURING_ISSUE);

			assertThat(List.of(withoutCoupon, unprepared, resting, turnedInactive))
				.allSatisfy(promotionId -> assertThat(todayCoupon(promotionId).isNull()).isTrue());
		}

		@Test
		@DisplayName("오늘 회차는 이벤트 날짜의 한국 시간 0시부터 발급 종료 전까지만 나오고, 미리 준비한 내일의 회차와 다른 이벤트의 회차는 나오지 않는다")
		void showsCouponOnlyOnItsEventDate() {
			long promotionId = createActivePromotion(promotion());
			long couponId = createPreparedCoupon(promotionId, campaign().put("issue_end_time", "18:00:00"));
			createPrepared(campaign());

			moveToKoreanTime("2027-01-04T23:59:59.999999");
			assertThat(todayCoupon(promotionId).isNull()).isTrue();
			moveToKoreanTime("2027-01-05T00:00:00");
			assertThat(todayCoupon(promotionId).get("id").asLong()).isEqualTo(couponId);
			moveToKoreanTime("2027-01-05T17:59:59.999999");
			assertThat(todayCoupon(promotionId).get("id").asLong()).isEqualTo(couponId);
			moveToKoreanTime("2027-01-05T18:00:00");
			assertThat(todayCoupon(promotionId).isNull()).isTrue();
		}

		@Test
		@DisplayName("ADMIN에게도 꺼진 이벤트와 없는 이벤트의 상세는 본문이 같은 404(CP020)이고, 숫자가 아닌 ID는 400(C004)다")
		void doesNotTellInactivePromotionFromMissingOne() {
			long inactive = createPromotion(promotion());

			Response response = viewPromotion(ADMIN, inactive);

			assertThat(response.outcome()).isEqualTo("404/CP020");
			assertThat(viewPromotion(ADMIN, MISSING_PROMOTION_ID)).isEqualTo(response);
			assertThat(call(ADMIN, MockMvcRequestBuilders.get(PROMOTIONS + "/noon")).outcome()).isEqualTo("400/C004");
		}

		@Test
		@DisplayName("어제 끝난 이벤트의 상세는 200이고 이름이 나오며 coupon과 next_issue_start_at은 null이다")
		void showsEndedPromotionWithoutCoupon() {
			long promotionId = createActivePromotion(promotion().put("end_date", "2027-01-05"));
			createPreparedCoupon(promotionId, campaign());
			moveToKoreanTime("2027-01-06T00:00:00");

			Response response = viewPromotion(MEMBER, promotionId);

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().get("name").asString()).isEqualTo("매일 정오 쿠폰");
			assertThat(response.data().get("coupon").isNull()).isTrue();
			assertThat(response.data().get("next_issue_start_at").isNull()).isTrue();
		}
	}

	@Nested
	@DisplayName("오늘 회차의 상태")
	class IssuanceStatusTest {

		@Test
		@DisplayName("발급 시작 1마이크로초 전까지 UPCOMING이고 정각부터 OPEN이다")
		void opensAtIssueStart() {
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, campaign());

			moveTo(ISSUE_START.minusNanos(1000));
			assertThat(status(promotionId)).isEqualTo("UPCOMING");
			moveTo(ISSUE_START);
			assertThat(status(promotionId)).isEqualTo("OPEN");
		}

		@Test
		@DisplayName("총수량이 모두 확정돼도 한 건이 저장되기 전이면 OPEN이고, 저장되고 1초가 지나면 SOLD_OUT이다")
		void isSoldOutAfterEveryIssueIsSaved() {
			acknowledgeWithoutSaving();
			long promotionId = createActivePromotion(promotion());
			long couponId = createPreparedCoupon(promotionId, campaign().put("total_quantity", 2));
			moveTo(DURING_ISSUE);
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			assertThat(issue(OTHER, couponId).status()).isEqualTo(201);

			saveWaiting(OTHER);
			assertThat(status(promotionId)).isEqualTo("OPEN");

			saveWaiting(MEMBER);
			assertThat(status(promotionId)).isEqualTo("SOLD_OUT");
		}

		@Test
		@DisplayName("보유 쿠폰 행이 아니라 저장된 발급 수로 매진을 정하고, 앱의 시각이 발급 시작 전이어도 DB 시각을 따른다")
		void usesSavedCountAndDatabaseClock() {
			long promotionId = createActivePromotion(promotion());
			long couponId = createPreparedCoupon(promotionId, campaign().put("total_quantity", 2));
			moveTo(DURING_ISSUE);
			willReturn(LocalDateTime.ofInstant(ISSUE_START.minusSeconds(1), ZoneOffset.UTC)).given(timeProvider).now();
			assertThat(status(promotionId)).isEqualTo("OPEN");

			jdbc.update("INSERT INTO coupon_saved_count (coupon_id, saved_count) VALUES (?, 2)", couponId);

			assertThat(status(promotionId)).isEqualTo("SOLD_OUT");
		}

		private String status(long promotionId) {
			return todayCoupon(promotionId).get("issuance_status").asString();
		}
	}

	@Nested
	@DisplayName("서버 시각")
	class ServerTimeTest {

		@Test
		@DisplayName("발급 시작 1마이크로초 전과 정각의 server_time은 앱의 시각이 아니라 상태를 정한 DB 시각이다")
		void showsDatabaseTimeThatDecidedStatus() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, couponOn("2026-12-28"));

			moveToKoreanTime("2026-12-28T11:59:59.999999");
			setApplicationTime("2026-12-28T04:00:00");
			assertShown(promotionId, "UPCOMING", "2026-12-28T02:59:59.999999Z");
			moveToKoreanTime("2026-12-28T12:00:00");
			setApplicationTime("2026-12-28T02:00:00");
			assertShown(promotionId, "OPEN", "2026-12-28T03:00:00Z");
		}

		@Test
		@DisplayName("조회하는 사이 발급 시작이 지나도 UPCOMING인 응답의 server_time은 발급 시작 전이다")
		void showsSameTimeAsStatusWhenIssueStartsMeanwhile() {
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, campaign());
			willReturn(toUtc(ISSUE_START.minusNanos(1000)), toUtc(ISSUE_START)).given(couponReader).readDatabaseNow();

			assertShown(promotionId, "UPCOMING", "2027-01-04T23:59:59.999999Z");
		}

		@Test
		@DisplayName("오늘 회차를 준비하지 못했거나 어제 끝난 이벤트도 coupon은 null이지만 server_time은 조회한 시각이다")
		void showsTimeWithoutCoupon() {
			moveToKoreanTime("2026-12-27T09:00:00");
			long unprepared = createActivePromotion(promotion());
			createCoupon(unprepared, couponOn("2026-12-28"));
			long ended = createActivePromotion(promotion().put("end_date", "2026-12-27"));

			moveToKoreanTime("2026-12-28T12:00:00");

			assertShown(unprepared, null, "2026-12-28T03:00:00Z");
			assertShown(ended, null, "2026-12-28T03:00:00Z");
		}

		/** 상세의 오늘 회차 상태(없어야 하면 null)와 서버 시각 */
		private void assertShown(long promotionId, String issuanceStatus, String serverTime) {
			Response response = viewPromotion(MEMBER, promotionId);
			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().at("/coupon/issuance_status").asString(null)).isEqualTo(issuanceStatus);
			assertThat(response.data().path("server_time").asString(null)).isEqualTo(serverTime);
		}

		/** DB 시각은 그대로 두고 앱의 시각만 바꿈 */
		private void setApplicationTime(String utc) {
			willReturn(LocalDateTime.parse(utc)).given(timeProvider).now();
		}

		private LocalDateTime toUtc(Instant instant) {
			return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
		}
	}

	@Nested
	@DisplayName("1초까지 다시 쓰는 상세")
	class ReuseTest {

		@Test
		@DisplayName("1초 안에 다시 조회하면 켜진 이벤트든 꺼지거나 없는 이벤트든 SQL을 보내지 않고 트랜잭션도 열지 않는다")
		void readsNothingWithinSecond() {
			long active = createActivePromotion(promotion());
			long inactive = createPromotion(promotion());

			assertThat(List.of(active, inactive, MISSING_PROMOTION_ID)).allSatisfy(promotionId -> {
				Response first = viewPromotion(MEMBER, promotionId);
				assertThat(countSql(() -> assertThat(viewPromotionAgain(OTHER, promotionId)).isEqualTo(first)))
					.isZero();
				assertThat(countTransactions(() -> viewPromotionAgain(null, promotionId))).isZero();
			});
		}

		@Test
		@DisplayName("방금 조회한 이벤트의 이름을 바꾸면 1초가 지나기 전에는 이전 이름이고 1초부터 새 이름이다")
		void showsNewNameAfterSecond() {
			long promotionId = createActivePromotion(promotion());
			assertThat(nameOf(viewPromotion(MEMBER, promotionId))).isEqualTo("매일 정오 쿠폰");

			changePromotion(promotionId, "{\"name\":\"새 이름\"}");

			elapse(Duration.ofSeconds(1).minusNanos(1));
			assertThat(nameOf(viewPromotionAgain(MEMBER, promotionId))).isEqualTo("매일 정오 쿠폰");
			elapse(Duration.ofNanos(1));
			assertThat(nameOf(viewPromotionAgain(MEMBER, promotionId))).isEqualTo("새 이름");
		}

		@Test
		@DisplayName("꺼진 이벤트를 조회한 직후 켜면 1초가 지나기 전에는 404(CP020)이고 1초부터 200이다")
		void showsTurnedOnPromotionAfterSecond() {
			long promotionId = createActivePromotion(promotion());
			changePromotion(promotionId, "{\"is_active\":false}");
			assertThat(viewPromotion(MEMBER, promotionId).outcome()).isEqualTo("404/CP020");

			changePromotion(promotionId, "{\"is_active\":true}");

			assertThat(viewPromotionAgain(MEMBER, promotionId).outcome()).isEqualTo("404/CP020");
			elapse(Duration.ofSeconds(1));
			assertThat(viewPromotionAgain(MEMBER, promotionId).outcome()).isEqualTo("200/");
		}

		@Test
		@DisplayName("발급 시작 0.5초 전에 UPCOMING을 조회했어도 정각에는 다시 읽지 않고 OPEN이며 server_time은 정각이다")
		void opensAtIssueStartWithoutReading() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, couponOn("2026-12-28"));
			moveToKoreanTime("2026-12-28T11:59:59.5");
			assertShown(viewPromotion(MEMBER, promotionId), "UPCOMING", "2026-12-28T02:59:59.500Z");

			elapse(Duration.ofMillis(500));

			assertThat(countSql(() -> assertShown(viewPromotionAgain(MEMBER, promotionId), "OPEN",
				"2026-12-28T03:00:00Z"))).isZero();
		}

		@Test
		@DisplayName("발급 종료 0.5초 전에 OPEN을 조회했어도 정각에는 다시 읽지 않고 coupon이 null이고 다음 시작은 내일이다")
		void hidesCouponAtIssueEndWithoutReading() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion().put("issue_end_time", "18:00:00"));
			createPreparedCoupon(promotionId, couponOn("2026-12-28"));
			moveToKoreanTime("2026-12-28T17:59:59.5");
			assertShown(viewPromotion(MEMBER, promotionId), "OPEN", "2026-12-28T08:59:59.500Z");

			elapse(Duration.ofMillis(500));

			assertThat(countSql(() -> {
				Response response = viewPromotionAgain(MEMBER, promotionId);
				assertShown(response, null, "2026-12-28T09:00:00Z");
				assertThat(response.data().get("coupon").isNull()).isTrue();
				assertThat(response.data().get("next_issue_start_at").asString()).isEqualTo("2026-12-29T03:00:00Z");
			})).isZero();
		}

		@Test
		@DisplayName("한국 날짜가 바뀌기 0.5초 전에 조회했어도 0시 정각에는 다시 읽지 않고 미리 준비한 새 오늘의 회차가 나온다")
		void showsCouponOfNewDateWithoutReading() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, couponOn("2026-12-29"));
			moveToKoreanTime("2026-12-28T23:59:59.5");
			assertShown(viewPromotion(MEMBER, promotionId), null, "2026-12-28T14:59:59.500Z");

			elapse(Duration.ofMillis(500));

			assertThat(countSql(() -> {
				Response response = viewPromotionAgain(MEMBER, promotionId);
				assertShown(response, "UPCOMING", "2026-12-28T15:00:00Z");
				assertThat(response.data().at("/coupon/event_date").asString()).isEqualTo("2026-12-29");
			})).isZero();
		}

		@Test
		@DisplayName("커밋하지 않은 이름을 쓴 트랜잭션 안에서 조회해도 커밋된 이름을 읽어, 다른 요청에 커밋되지 않은 이름이 나오지 않는다")
		void readsOnlyCommittedPromotion() {
			long promotionId = createActivePromotion(promotion());

			new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				jdbc.update("UPDATE promotion SET name = '커밋 전 이름' WHERE id = ?", promotionId);
				viewPromotion(MEMBER, promotionId);
				status.setRollbackOnly();
			});

			assertThat(nameOf(viewPromotionAgain(MEMBER, promotionId))).isEqualTo("매일 정오 쿠폰");
		}

		@Test
		@DisplayName("읽지 못하면 500(C003)이고, 1초가 지나지 않았어도 다시 읽을 수 있게 되면 바로 200이다")
		void readsAgainRightAfterFailure() {
			long promotionId = createActivePromotion(promotion());
			willThrow(new DataAccessResourceFailureException("database down")).given(couponReader).readDatabaseNow();
			assertThat(viewPromotion(MEMBER, promotionId).outcome()).isEqualTo("500/C003");

			willReturn(LocalDateTime.ofInstant(BEFORE_START, ZoneOffset.UTC)).given(couponReader).readDatabaseNow();

			assertThat(viewPromotionAgain(MEMBER, promotionId).outcome()).isEqualTo("200/");
		}

		private String nameOf(Response response) {
			return response.data().get("name").asString();
		}

		/** 오늘 회차 상태(없어야 하면 null)와 서버 시각 */
		private void assertShown(Response response, String issuanceStatus, String serverTime) {
			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().at("/coupon/issuance_status").asString(null)).isEqualTo(issuanceStatus);
			assertThat(Instant.parse(response.data().get("server_time").asString())).isEqualTo(serverTime);
		}
	}

	@Nested
	@DisplayName("다음에 열리는 시각")
	class NextIssueStartTest {

		@Test
		@DisplayName("오늘 회차를 준비하기 전에는 오늘의 발급 시작이고, 준비한 뒤에는 발급 전·중·매진과 관계없이 내일의 발급 시작이다")
		void movesToTomorrowOnceTodayCouponIsShown() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion().put("total_quantity", 1));
			assertShown(promotionId, null, "2026-12-28T03:00:00Z");
			long couponId = createCoupon(promotionId, couponOn("2026-12-28"));
			assertShown(promotionId, null, "2026-12-28T03:00:00Z");

			assertThat(prepare(couponId).status()).isEqualTo(200);
			assertShown(promotionId, "UPCOMING", "2026-12-29T03:00:00Z");
			moveToKoreanTime("2026-12-28T12:00:00");
			assertShown(promotionId, "OPEN", "2026-12-29T03:00:00Z");
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
			assertShown(promotionId, "SOLD_OUT", "2026-12-29T03:00:00Z");
		}

		@Test
		@DisplayName("시작일 전이면 시작일의 발급 시작이다")
		void showsFirstDayBeforePromotionStarts() {
			moveToKoreanTime("2026-12-28T09:00:00");
			long promotionId = createActivePromotion(promotion().put("start_date", "2027-01-01"));

			assertShown(promotionId, null, "2027-01-01T03:00:00Z");
		}

		@Test
		@DisplayName("비활성 회차를 만들어 둔 날은 건너뛰고, 시작 시각을 다르게 만든 날은 그 회차의 발급 시작이다")
		void followsCouponsCreatedInAdvance() {
			moveToKoreanTime("2026-12-28T09:00:00");
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, couponOn("2026-12-28"));
			createCoupon(promotionId, couponOn("2026-12-29").put("is_active", false));
			createCoupon(promotionId, couponOn("2026-12-30").put("issue_start_time", "15:00:00"));
			moveToKoreanTime("2026-12-28T13:00:00");

			assertShown(promotionId, "OPEN", "2026-12-30T06:00:00Z");
		}

		@Test
		@DisplayName("마지막 날의 회차가 매진되면 null이다")
		void showsNothingOnLastDay() {
			moveToKoreanTime("2026-12-28T09:00:00");
			long promotionId = createActivePromotion(
				promotion().put("end_date", "2026-12-28").put("total_quantity", 1));
			long couponId = createPreparedCoupon(promotionId, couponOn("2026-12-28"));
			moveToKoreanTime("2026-12-28T13:00:00");
			assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

			assertShown(promotionId, "SOLD_OUT", null);
		}

		@Test
		@DisplayName("오늘 회차를 준비하지 못한 채 발급 시작이 지나면 내일이고, 관리자가 시작을 늦추면 오늘의 새 시작이다")
		void skipsCouponNotOpenedInTime() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion());
			long couponId = createCoupon(promotionId, couponOn("2026-12-28"));

			moveToKoreanTime("2026-12-28T12:00:00");
			assertShown(promotionId, null, "2026-12-29T03:00:00Z");

			assertThat(update(couponId, "{\"issue_start_at\":\"2026-12-28T15:00:00+09:00\"}").status()).isEqualTo(200);
			assertShown(promotionId, null, "2026-12-28T06:00:00Z");
		}

		@Test
		@DisplayName("회차가 없는 오늘은 발급 시작 1마이크로초 전까지 오늘이고 정각부터 내일이다")
		void skipsTodaySinceIssueStart() {
			long promotionId = createActivePromotion(promotion());

			moveToKoreanTime("2026-12-28T11:59:59.999999");
			assertShown(promotionId, null, "2026-12-28T03:00:00Z");
			moveToKoreanTime("2026-12-28T12:00:00");
			assertShown(promotionId, null, "2026-12-29T03:00:00Z");
		}

		@Test
		@DisplayName("발급 시작이 한국 시간 새벽이라 UTC 날짜가 하루 앞서도 한국 날짜의 발급 시작이고, 준비한 회차의 event_date는 한국 날짜다")
		void showsEarlyMorningStart() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long promotionId = createActivePromotion(promotion().put("issue_start_time", "01:00"));

			assertShown(promotionId, null, "2026-12-27T16:00:00Z");
			createPreparedCoupon(promotionId, couponOn("2026-12-28"));
			JsonNode coupon = todayCoupon(promotionId);
			assertThat(coupon.get("issue_start_at").asString()).isEqualTo("2026-12-27T16:00:00Z");
			assertThat(coupon.get("event_date").asString()).isEqualTo("2026-12-28");
		}

		@Test
		@DisplayName("쉬는 회차가 하루든 열흘이든 SQL은 이벤트와 회차, 저장된 발급 수를 한 번씩 읽는 세 번이다")
		void readsCouponsOnce() {
			moveToKoreanTime("2026-12-28T00:03:00");
			long oneDay = createActivePromotion(promotion());
			createCoupon(oneDay, couponOn("2026-12-28").put("is_active", false));
			long tenDays = createActivePromotion(promotion());
			LocalDate.parse("2026-12-28").datesUntil(LocalDate.parse("2027-01-07"))
				.forEach(date -> createCoupon(tenDays, couponOn(date.toString()).put("is_active", false)));

			assertThat(countSql(() -> assertShown(oneDay, null, "2026-12-29T03:00:00Z"))).isEqualTo(3);
			assertThat(countSql(() -> assertShown(tenDays, null, "2027-01-07T03:00:00Z"))).isEqualTo(3);
		}

		/** 상세의 오늘 회차 상태와 다음에 열리는 시각, 없어야 하면 null */
		private void assertShown(long promotionId, String issuanceStatus, String nextIssueStartAt) {
			Response response = viewPromotion(MEMBER, promotionId);
			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().at("/coupon/issuance_status").asString(null)).isEqualTo(issuanceStatus);
			assertThat(response.data().get("next_issue_start_at").asString(null)).isEqualTo(nextIssueStartAt);
		}
	}

	@Nested
	@DisplayName("로그인 여부")
	class AnonymousTest {

		@Test
		@DisplayName("로그인하지 않은 요청과 ADMIN에게도 회원이 받는 것과 본문이 같은 목록과 상세가 200으로 나온다")
		void showsSamePromotionsToEveryone() {
			long promotionId = createActivePromotion(promotion());
			createPreparedCoupon(promotionId, campaign());
			moveTo(DURING_ISSUE);

			Response list = viewPromotions(null);
			Response detail = viewPromotion(null, promotionId);

			assertThat(list.status()).isEqualTo(200);
			assertThat(ids(list, "id")).containsExactly(promotionId);
			assertThat(detail.status()).isEqualTo(200);
			assertThat(detail.data().at("/coupon/issuance_status").asString()).isEqualTo("OPEN");
			assertThat(List.of(viewPromotions(MEMBER), viewPromotions(ADMIN))).containsOnly(list);
			assertThat(List.of(viewPromotion(MEMBER, promotionId), viewPromotion(ADMIN, promotionId)))
				.containsOnly(detail);
		}

		@Test
		@DisplayName("만료된 세션의 쿠키로, 그리고 세션 저장소가 멈춘 동안 로그인한 회원의 쿠키로 조회해도 401이 아니라 쿠키 없이 보낸 요청과 같다")
		void showsPromotionsWhenSessionCannotBeChecked() {
			long promotionId = createActivePromotion(promotion());
			Response list = viewPromotions(null);
			Response detail = viewPromotion(null, promotionId);
			assertThat(List.of(list, detail)).extracting(Response::status).containsOnly(200);
			Cookie expired = new Cookie("SESSION_ID", "expired-session");

			assertThat(call(null, MockMvcRequestBuilders.get(PROMOTIONS).cookie(expired))).isEqualTo(list);
			assertThat(call(null, MockMvcRequestBuilders.get(PROMOTIONS + "/{id}", promotionId).cookie(expired)))
				.isEqualTo(detail);

			viewPromotions(MEMBER);
			willThrow(new RedisConnectionFailureException("session store down")).given(sessions).touch(any());
			assertThat(viewPromotions(MEMBER)).isEqualTo(list);
			assertThat(viewPromotion(MEMBER, promotionId)).isEqualTo(detail);
		}
	}

	/** 켜진 이벤트의 회차를 재고까지 준비 */
	private long createPreparedCoupon(long promotionId, JsonNode body) {
		long couponId = createCoupon(promotionId, body);
		assertThat(prepare(couponId).status()).isEqualTo(200);
		return couponId;
	}

	private String imageUrl(long promotionId) {
		JsonNode promotion = getPromotion(promotionId).data();
		return promotion.get("image_url").asString();
	}
}
