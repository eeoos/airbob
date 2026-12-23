package kr.kro.airbob.core.domain.coupon.redis;

import static kr.kro.airbob.core.domain.coupon.redis.CouponRedisFixture.micros;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.coupon.CouponIssueId;
import kr.kro.airbob.testsupport.CouponRedisContainer;

/**
 * 메모리 한도를 쓰는 양보다 낮춰 찬 상태를 만들므로 공유 컨테이너 대신 이 클래스만 쓰는 컨테이너
 */
@Tag("context")
@DisplayName("메모리가 찬 쿠폰 전용 Redis")
class CouponRedisOutOfMemoryIntegrationTest {

	private static final long COUPON = 7;
	private static final long HOLDER = 100;
	private static final long MEMBER = 101;
	private static final Instant NOW = Instant.parse("2026-12-23T03:00:00.123456Z");

	private static final CouponRedisContainer REDIS = new CouponRedisContainer();

	private CouponRedisFixture redis;
	private CouponRedisClient client;
	private CouponIssuanceStore store;
	private CouponIssueId held;

	@BeforeAll
	static void startContainer() {
		REDIS.start();
	}

	@AfterAll
	static void stopContainer() {
		REDIS.stop();
	}

	@BeforeEach
	void fillMemoryAfterOneIssue() {
		REDIS.redisCli("CONFIG", "SET", "maxmemory", "256mb");
		redis = new CouponRedisFixture(REDIS);
		redis.clear();
		client = new CouponRedisConfiguration().couponRedisClient(REDIS.properties());
		store = new CouponIssuanceStore(client, "local now = " + micros(NOW) + "\n");
		redis.markReady();
		redis.createCampaign(COUPON, 10, NOW.minus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(1)));
		held = store.issue(COUPON, HOLDER).issueId().orElseThrow();
		REDIS.redisCli("CONFIG", "SET", "maxmemory", "1mb");
	}

	@AfterEach
	void disconnect() {
		client.destroy();
		redis.close();
	}

	@Test
	@DisplayName("발급은 실행되지 않은 것으로 거절하고 번호, 회원 기록, 저장 대기를 하나도 바꾸지 않는다")
	void rejectsIssueWithoutAnyChange() {
		assertIssueRejectedWithoutAnyChange();
	}

	@Test
	@DisplayName("돌려받은 번호가 있어도 그 번호를 잃지 않고 거절하고, 메모리가 비면 그 번호로 확정한다")
	void keepsReturnedNumberWhenRejected() {
		REDIS.redisCli("CONFIG", "SET", "maxmemory", "256mb");
		redis.changeCampaign(COUPON, "last", "5");
		redis.addReturned(COUPON, 3);
		REDIS.redisCli("CONFIG", "SET", "maxmemory", "1mb");

		assertIssueRejectedWithoutAnyChange();

		REDIS.redisCli("CONFIG", "SET", "maxmemory", "256mb");
		assertThat(store.issue(COUPON, MEMBER).issueId()).contains(new CouponIssueId(COUPON, MEMBER, 3, NOW));
	}

	@Test
	@DisplayName("저장됨 표시와 발급 여부 확인은 계속 실행해 저장 대기가 쌓이지 않는다")
	void keepsMarkingSaved() {
		assertThat(store.find(COUPON, HOLDER)).isEqualTo(CouponIssueLookup.SAVING);

		store.markSaved(List.of(held));

		assertThat(store.find(COUPON, HOLDER)).isEqualTo(CouponIssueLookup.SAVED);
		assertThat(redis.waiting("pending")).isEmpty();
	}

	@Test
	@DisplayName("격리 표시와 발급 취소도 계속 실행한다")
	void keepsQuarantiningAndCanceling() {
		store.quarantine(held);
		assertThat(redis.waiting("pending")).isEmpty();

		store.cancel(List.of(held), true);
		assertThat(redis.members(COUPON)).isEmpty();
		assertThat(redis.returned(COUPON)).containsExactly("1");
	}

	private void assertIssueRejectedWithoutAnyChange() {
		Map<String, Object> before = redis.contents();

		assertThatThrownBy(() -> store.issue(COUPON, MEMBER))
			.isInstanceOf(CouponRedisRejectedException.class)
			.rootCause().hasMessageStartingWith("OOM");

		assertThat(redis.contents()).isEqualTo(before);
	}
}
