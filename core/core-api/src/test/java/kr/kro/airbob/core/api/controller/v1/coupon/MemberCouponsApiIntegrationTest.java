package kr.kro.airbob.core.api.controller.v1.coupon;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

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
}
