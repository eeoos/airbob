package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

@DisplayName("쿠폰 캠페인 목록 명세의 HTTP·MySQL 계약")
class CouponCampaignListingApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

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
	@DisplayName("로그인하지 않으면 잘못된 size보다 먼저 401(M004)로 거절한다")
	void rejectsAnonymousBeforeSizeCheck() {
		assertThat(call(null, MockMvcRequestBuilders.get(CAMPAIGNS + "?size=0")).outcome()).isEqualTo("401/M004");
	}
}
