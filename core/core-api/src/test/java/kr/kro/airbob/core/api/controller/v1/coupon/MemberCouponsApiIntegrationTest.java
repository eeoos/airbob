package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.coupon.CouponUsageManager;

@DisplayName("쿠폰함 명세의 HTTP·MySQL 계약")
class MemberCouponsApiIntegrationTest extends SharedRedisCouponApiScenarioSupport {

	private static final long RESERVATION_ID = 100L;
	private static final long ORIGINAL_AMOUNT = 100_000L;

	@Autowired
	private CouponUsageManager usage;

	@Test
	@DisplayName("쿼리에 다른 회원의 ID를 넣어도 세션 회원의 쿠폰만 나온다")
	void ignoresMemberIdInQuery() {
		long mine = createPrepared(campaign());
		long others = createPrepared(campaign());
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, mine).status()).isEqualTo(201);
		assertThat(issue(OTHER, others).status()).isEqualTo(201);

		assertThat(ids(getMyCoupons(MEMBER, "?member_id=" + OTHER + "&memberId=" + OTHER), "coupon_id"))
			.containsExactly(mine);
	}

	@Test
	@DisplayName("다른 회원이 받은 커서를 보내면 그 위치보다 먼저 저장된 본인 쿠폰만 나온다")
	void readsOwnCouponsWithCursorOfAnotherMember() {
		List<Long> campaigns = List.of(createPrepared(campaign()), createPrepared(campaign()),
			createPrepared(campaign()));
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, campaigns.get(0)).status()).isEqualTo(201);
		campaigns.forEach(couponId -> assertThat(issue(OTHER, couponId).status()).isEqualTo(201));
		assertThat(issue(MEMBER, campaigns.get(1)).status()).isEqualTo(201);
		String cursor = getMyCoupons(OTHER, "?size=1").data().at("/page_info/next_cursor").asString();

		assertThat(ids(getMyCoupons(MEMBER, "?cursor=" + cursor), "coupon_id")).containsExactly(campaigns.get(0));
	}

	@Test
	@DisplayName("filterType이 빈 값이거나 filter_type으로 오면 모든 상태가 나오고, 값의 앞뒤 공백은 무시한다")
	void readsFilterTypeAsBlankPaddedOrMisnamed() {
		long expired = createPrepared(campaign());
		long available = createPrepared(campaign().put("usable_until", USABLE_UNTIL.plusSeconds(1).toString()));
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, expired).status()).isEqualTo(201);
		assertThat(issue(MEMBER, available).status()).isEqualTo(201);
		moveTo(USABLE_UNTIL);

		assertThat(ids(getMyCoupons(MEMBER, "?filterType="), "coupon_id")).containsExactly(available, expired);
		assertThat(ids(getMyCoupons(MEMBER, "?filter_type=CURRENT"), "coupon_id")).containsExactly(available, expired);
		assertThat(ids(getMyCoupons(MEMBER, "?filterType= HISTORY "), "coupon_id")).containsExactly(expired);
	}

	@ParameterizedTest
	@ValueSource(strings = {"current", "USED", "ALL"})
	@DisplayName("정해지지 않은 filterType은 400/C004와 filterType 필드로 거절하고, 세션이 없으면 401/M004가 먼저다")
	void rejectsUnknownFilterType(String filterType) {
		Response response = getMyCoupons(MEMBER, "?filterType=" + filterType);

		assertThat(response.outcome()).isEqualTo("400/C004");
		assertThat(response.errorFields()).containsExactly("filterType");
		assertThat(call(null, MockMvcRequestBuilders.get(MY_COUPONS + "?filterType=" + filterType)).outcome())
			.isEqualTo("401/M004");
	}

	@Test
	@DisplayName("다른 필터에서 받은 커서를 보내면 그 위치보다 먼저 저장된 쿠폰을 이번 필터로 조회한다")
	void readsAnotherFilterFromCursorPosition() {
		String laterEnd = USABLE_UNTIL.plusSeconds(1).toString();
		List<Long> campaigns = List.of(createPrepared(campaign()),
			createPrepared(campaign().put("usable_until", laterEnd)), createPrepared(campaign()),
			createPrepared(campaign().put("usable_until", laterEnd)));
		moveTo(DURING_ISSUE);
		campaigns.forEach(couponId -> assertThat(issue(MEMBER, couponId).status()).isEqualTo(201));
		moveTo(USABLE_UNTIL);
		Response current = getMyCoupons(MEMBER, "?filterType=CURRENT&size=1");
		assertThat(ids(current, "coupon_id")).containsExactly(campaigns.get(3));
		String cursor = current.data().at("/page_info/next_cursor").asString();

		assertThat(ids(getMyCoupons(MEMBER, "?filterType=HISTORY&cursor=" + cursor), "coupon_id"))
			.containsExactly(campaigns.get(2), campaigns.get(0));
	}

	@Test
	@DisplayName("예약에 쓴 쿠폰은 HISTORY에 나오고, 사용 기간 안에 복원되면 AVAILABLE과 CURRENT로 돌아온다")
	void movesBetweenFiltersOnUsageAndRestoration() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		usage.use(MEMBER, couponId, RESERVATION_ID, ORIGINAL_AMOUNT);
		assertThat(statuses("AVAILABLE")).isEmpty();
		assertThat(statuses("CURRENT")).isEmpty();
		assertThat(statuses("HISTORY")).containsExactly("USED");

		usage.restore(RESERVATION_ID);
		assertThat(statuses("AVAILABLE")).containsExactly("AVAILABLE");
		assertThat(statuses("CURRENT")).containsExactly("AVAILABLE");
		assertThat(statuses("HISTORY")).isEmpty();
	}

	@Test
	@DisplayName("사용 기간이 끝난 뒤 복원된 쿠폰은 HISTORY에만 EXPIRED로 나온다")
	void keepsCouponRestoredAfterUsablePeriodInHistory() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		usage.use(MEMBER, couponId, RESERVATION_ID, ORIGINAL_AMOUNT);
		moveTo(USABLE_UNTIL);

		usage.restore(RESERVATION_ID);

		assertThat(statuses("CURRENT")).isEmpty();
		assertThat(statuses("HISTORY")).containsExactly("EXPIRED");
	}

	@Test
	@DisplayName("복원된 쿠폰은 CURRENT에서도 저장된 순서를 지켜 나중에 저장된 쿠폰 뒤에 나온다")
	void keepsSavedOrderOfRestoredCoupon() {
		long restored = createPrepared(campaign());
		long savedLater = createPrepared(campaign());
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, restored).status()).isEqualTo(201);
		assertThat(issue(MEMBER, savedLater).status()).isEqualTo(201);
		usage.use(MEMBER, restored, RESERVATION_ID, ORIGINAL_AMOUNT);
		assertThat(ids(getMyCoupons(MEMBER, "?filterType=CURRENT"), "coupon_id")).containsExactly(savedLater);

		usage.restore(RESERVATION_ID);

		assertThat(ids(getMyCoupons(MEMBER, "?filterType=CURRENT"), "coupon_id"))
			.containsExactly(savedLater, restored);
	}

	@Test
	@DisplayName("예약에 쓴 쿠폰은 USED이고, 복원되면 조회 시점의 사용 기간에 따라 AVAILABLE이나 EXPIRED로 한 장 나온다")
	void followsUsageAndRestoration() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		usage.use(MEMBER, couponId, RESERVATION_ID, ORIGINAL_AMOUNT);
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("USED");

		usage.restore(RESERVATION_ID);
		assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("AVAILABLE");

		moveTo(USABLE_UNTIL);
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("EXPIRED");
	}

	@Test
	@DisplayName("예약에 쓴 쿠폰이 사용 기간이 끝난 뒤 복원되면 USED에서 EXPIRED로 바뀌어 한 장 나온다")
	void showsExpiredWhenRestoredAfterUsablePeriod() {
		long couponId = createOpen(campaign());
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);
		usage.use(MEMBER, couponId, RESERVATION_ID, ORIGINAL_AMOUNT);
		moveTo(USABLE_UNTIL);
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("USED");

		usage.restore(RESERVATION_ID);

		assertThat(ids(getMyCoupons(MEMBER, ""), "coupon_id")).containsExactly(couponId);
		assertThat(owned(MEMBER, couponId).get("status").asString()).isEqualTo("EXPIRED");
	}

	@Test
	@DisplayName("로그인한 뒤 휴면으로 바뀐 회원도 남은 세션으로 보유 쿠폰을 이전과 같은 상태로 본다")
	void keepsCouponsOfDormantMember() {
		long used = createPrepared(campaign());
		long available = createPrepared(campaign());
		moveTo(DURING_ISSUE);
		assertThat(issue(MEMBER, used).status()).isEqualTo(201);
		assertThat(issue(MEMBER, available).status()).isEqualTo(201);
		usage.use(MEMBER, used, RESERVATION_ID, ORIGINAL_AMOUNT);

		jdbc.update("UPDATE member SET status = 'DORMANT' WHERE id = ?", MEMBER);

		assertThat(owned(MEMBER, used).get("status").asString()).isEqualTo("USED");
		assertThat(owned(MEMBER, available).get("status").asString()).isEqualTo("AVAILABLE");
	}

	@Test
	@DisplayName("오프셋을 붙여 보낸 사용 종료는 UTC 시각으로 나온다")
	void showsUsableUntilInUtc() {
		long couponId = createOpen(campaign().put("usable_until", "2027-03-01T00:00:00+09:00"));
		assertThat(issue(MEMBER, couponId).status()).isEqualTo(201);

		assertThat(owned(MEMBER, couponId).get("usable_until").asString()).isEqualTo("2027-02-28T15:00:00Z");
	}

	/** 그 필터로 조회한 쿠폰들의 상태 */
	private List<String> statuses(String filterType) {
		return StreamSupport.stream(
			getMyCoupons(MEMBER, "?filterType=" + filterType).data().get("infos").spliterator(), false)
			.map(coupon -> coupon.get("status").asString()).toList();
	}
}
