package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import jakarta.servlet.http.Cookie;

@DisplayName("쿠폰 캠페인 목록 명세의 HTTP·MySQL 계약")
class CouponCampaignListingApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final Instant BEFORE_EVENT = Instant.parse("2026-12-25T00:00:00Z");

	@Test
	@DisplayName("total_quantity는 발급이 진행돼도 줄지 않고, 모두 발급되면 이미 받은 회원에게도 SOLD_OUT으로 나온다")
	void keepsTotalQuantityWhileIssuing() {
		long couponId = createOpen(campaign().put("total_quantity", 2));

		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		assertThat(listed(couponId).get("total_quantity").asInt()).isEqualTo(2);
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("OPEN");

		assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
		assertThat(listed(couponId).get("total_quantity").asInt()).isEqualTo(2);
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("SOLD_OUT");
	}

	@Test
	@DisplayName("총수량이 모두 확정돼도 저장되지 않은 발급이 있으면 OPEN이고, 마지막 번호가 먼저 저장돼도 모두 저장된 뒤에야 SOLD_OUT이다")
	void showsSoldOutAfterEveryIssueIsSaved() {
		acknowledgeWithoutSaving();
		long couponId = createOpen(campaign().put("total_quantity", 2));
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		assertThat(issue(OTHER, couponId).status()).isEqualTo(201);
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("OPEN");

		saveWaiting(OTHER);
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("OPEN");

		saveWaiting(MEMBER);
		assertThat(listed(couponId).get("issuance_status").asString()).isEqualTo("SOLD_OUT");
	}

	@ParameterizedTest
	@CsvSource({"'', 20", "?size=50, 50"})
	@DisplayName("size를 생략하면 20개, 최댓값 50을 보내면 50개가 나오고 남은 캠페인이 있으면 has_next=true다")
	void limitsPageBySize(String query, int size) {
		for (int count = 0; count <= size; count++) {
			createPrepared(campaign().put("total_quantity", 1));
		}

		Response response = getCampaigns(MEMBER, query);

		assertThat(response.status()).isEqualTo(200);
		assertThat(ids(response, "id")).hasSize(size);
		assertThat(response.data().at("/page_info/current_size").asInt()).isEqualTo(size);
		assertThat(response.data().at("/page_info/has_next").asBoolean()).isTrue();
	}

	@Test
	@DisplayName("ADMIN에게도 일반 회원과 같은 캠페인만 보이고 재고를 준비하지 않은 캠페인은 나오지 않는다")
	void showsSameCampaignsToAdmin() {
		long prepared = createPrepared(campaign());
		create(campaign().put("name", "미준비 캠페인"));

		assertThat(ids(getCampaigns(ADMIN, ""), "id")).containsExactly(prepared)
			.isEqualTo(ids(getCampaigns(MEMBER, ""), "id"));
	}

	@Test
	@DisplayName("이벤트 캠페인의 event_date는 이벤트 날짜이고 이벤트 날짜 없이 만든 캠페인은 null이다")
	void showsEventDateOnlyForEventCampaign() {
		moveTo(BEFORE_EVENT);
		long event = createPrepared(eventCampaign("2026-12-28", "2026-12-28T12:00:00+09:00"));
		long ordinary = createPrepared(campaign());

		assertThat(listed(event).get("event_date").asString()).isEqualTo("2026-12-28");
		assertThat(listed(ordinary).get("event_date").isNull()).isTrue();
	}

	@Test
	@DisplayName("발급 시작의 UTC 날짜가 하루 앞서도 event_date는 한국의 이벤트 날짜다")
	void showsKoreanEventDateWhenIssueStartsOnPreviousUtcDate() {
		moveTo(BEFORE_EVENT);
		long couponId = createPrepared(eventCampaign("2026-12-28", "2026-12-27T17:00:00Z"));

		assertThat(listed(couponId).get("issue_start_at").asString()).isEqualTo("2026-12-27T17:00:00Z");
		assertThat(listed(couponId).get("event_date").asString()).isEqualTo("2026-12-28");
	}

	@Test
	@DisplayName("로그인하지 않아도 재고를 준비한 캠페인만 회원이 받는 것과 같은 본문으로 나온다")
	void showsSameCampaignsToAnonymous() {
		long prepared = createPrepared(campaign());
		create(campaign().put("name", "미준비 캠페인"));

		Response response = call(null, MockMvcRequestBuilders.get(CAMPAIGNS));

		assertThat(response.status()).isEqualTo(200);
		assertThat(ids(response, "id")).containsExactly(prepared);
		assertThat(response).isEqualTo(getCampaigns(MEMBER, ""));
	}

	@Test
	@DisplayName("로그인하지 않고 잘못된 size를 보내면 401이 아니라 400(C001)과 size 필드로 거절한다")
	void rejectsInvalidSizeFromAnonymous() {
		Response response = call(null, MockMvcRequestBuilders.get(CAMPAIGNS + "?size=0"));

		assertThat(response.outcome()).isEqualTo("400/C001");
		assertThat(response.errorFields()).containsExactly("size");
	}

	@Test
	@DisplayName("만료된 세션의 쿠키가 남아 있어도 401이 아니라 목록이 나온다")
	void showsCampaignsWithExpiredSessionCookie() {
		long prepared = createPrepared(campaign());

		Response response = call(null,
			MockMvcRequestBuilders.get(CAMPAIGNS).cookie(new Cookie("SESSION_ID", "expired-session")));

		assertThat(response.status()).isEqualTo(200);
		assertThat(ids(response, "id")).containsExactly(prepared);
	}
}
