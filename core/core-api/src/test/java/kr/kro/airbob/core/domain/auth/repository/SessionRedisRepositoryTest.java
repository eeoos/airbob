package kr.kro.airbob.core.domain.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import kr.kro.airbob.testsupport.SharedContainers;

// 실제 Redis에서 저장 형식, 수명, 무효화를 확인
// 수명 판단은 주입한 시계로 하므로 시계를 옮겨 1시간·12시간 경계를 확인
@ExtendWith(SharedContainers.CleanupExtension.class)
@Tag("context")
@DisplayName("세션 Redis 저장소")
class SessionRedisRepositoryTest {

	private static final Instant LOGIN = Instant.parse("2026-12-18T00:00:00Z");
	private static final Duration ALMOST_HOUR = Duration.ofMinutes(59).plusSeconds(59);

	private static LettuceConnectionFactory connections;
	private static StringRedisTemplate redis;

	private final AdjustableClock clock = new AdjustableClock(LOGIN);
	private SessionRedisRepository sessions;

	@BeforeAll
	static void connect() {
		connections = new LettuceConnectionFactory(SharedContainers.REDIS.getHost(),
			SharedContainers.REDIS.getMappedPort(6379));
		connections.afterPropertiesSet();
		redis = new StringRedisTemplate(connections);
	}

	@AfterAll
	static void disconnect() {
		connections.destroy();
	}

	@BeforeEach
	void setUp() {
		try (var connection = connections.getConnection()) {
			connection.serverCommands().flushDb();
		}
		sessions = new SessionRedisRepository(redis, clock);
	}

	@Test
	@DisplayName("세션은 회원 ID·세대·발급 시각·마지막 사용 시각을 담고 1시간 뒤 만료되며, 세대 키는 12시간 뒤 만료된다")
	void savesSessionWithGenerationAndLifetimes() {
		sessions.save("session-1", 10L);

		assertThat(redis.<String, String>opsForHash().entries("AUTH_SESSION:session-1"))
			.containsEntry("member_id", "10")
			.containsEntry("generation", redis.opsForValue().get("AUTH_SESSION_GENERATION:10"))
			.containsEntry("issued_at", Long.toString(LOGIN.toEpochMilli()))
			.containsEntry("last_used_at", Long.toString(LOGIN.toEpochMilli()));
		assertThat(redis.getExpire("AUTH_SESSION:session-1")).isBetween(3590L, 3600L);
		assertThat(redis.getExpire("AUTH_SESSION_GENERATION:10")).isBetween(43190L, 43200L);
		assertThat(sessions.touch("session-1")).contains(10L);
	}

	@Test
	@DisplayName("세대 키가 이미 있어도 새 세션을 저장하면 세대 키 수명을 다시 12시간으로 늘린다")
	void extendsExistingGenerationOnSave() {
		sessions.save("session-1", 10L);
		redis.expire("AUTH_SESSION_GENERATION:10", Duration.ofSeconds(5));

		sessions.save("session-2", 10L);

		assertThat(redis.getExpire("AUTH_SESSION_GENERATION:10")).isBetween(43190L, 43200L);
		assertThat(redis.opsForHash().get("AUTH_SESSION:session-2", "generation"))
			.isEqualTo(redis.opsForHash().get("AUTH_SESSION:session-1", "generation"));
	}

	@Test
	@DisplayName("같은 회원의 세션은 같은 세대를 쓰고, 마지막 요청 뒤 1시간 안에 다시 쓰면 그때부터 다시 1시간이다")
	void slidesIdleTimeoutWhileUsed() {
		sessions.save("session-1", 10L);
		sessions.save("session-2", 10L);
		assertThat(redis.opsForHash().get("AUTH_SESSION:session-2", "generation"))
			.isEqualTo(redis.opsForHash().get("AUTH_SESSION:session-1", "generation"));

		clock.set(LOGIN.plus(ALMOST_HOUR));
		assertThat(sessions.touch("session-1")).contains(10L);
		assertThat(redis.opsForHash().get("AUTH_SESSION:session-1", "last_used_at"))
			.isEqualTo(Long.toString(clock.millis()));
		assertThat(redis.getExpire("AUTH_SESSION:session-1")).isBetween(3590L, 3600L);

		clock.set(LOGIN.plus(ALMOST_HOUR).plus(ALMOST_HOUR));
		assertThat(sessions.touch("session-1")).contains(10L);
	}

	@Test
	@DisplayName("마지막 요청 뒤 정확히 1시간이 지나면 무효이고 그 세션 키를 지운다")
	void expiresAfterIdleTimeout() {
		sessions.save("session-1", 10L);

		clock.set(LOGIN.plus(Duration.ofHours(1)));

		assertThat(sessions.touch("session-1")).isEmpty();
		assertThat(redis.hasKey("AUTH_SESSION:session-1")).isFalse();
	}

	@Test
	@DisplayName("1시간 안쪽 간격으로 계속 써도 발급 뒤 12시간이 되면 무효이고, 그 직전 만료는 남은 시간까지만 늘린다")
	void expiresAfterAbsoluteTimeout() {
		sessions.save("session-1", 10L);
		Instant now = LOGIN;
		while (now.plus(ALMOST_HOUR).isBefore(LOGIN.plus(Duration.ofHours(12)))) {
			now = now.plus(ALMOST_HOUR);
			clock.set(now);
			assertThat(sessions.touch("session-1")).as(now.toString()).contains(10L);
		}
		assertThat(redis.getExpire("AUTH_SESSION:session-1", TimeUnit.MILLISECONDS))
			.isLessThanOrEqualTo(Duration.between(now, LOGIN.plus(Duration.ofHours(12))).toMillis());

		clock.set(LOGIN.plus(Duration.ofHours(12)));

		assertThat(sessions.touch("session-1")).isEmpty();
		assertThat(redis.hasKey("AUTH_SESSION:session-1")).isFalse();
	}

	@Test
	@DisplayName("회원의 모든 세션 무효화는 세대 키 하나를 지우고, 다른 회원의 세션은 그대로다")
	void invalidatesAllSessionsOfOneMember() {
		sessions.save("session-1", 10L);
		sessions.save("session-2", 10L);
		sessions.save("other-session", 20L);

		sessions.invalidateAll(10L);

		assertThat(redis.hasKey("AUTH_SESSION_GENERATION:10")).isFalse();
		assertThat(sessions.touch("session-1")).isEmpty();
		assertThat(sessions.touch("session-2")).isEmpty();
		assertThat(sessions.touch("other-session")).contains(20L);
	}

	@Test
	@DisplayName("무효화 뒤 다시 로그인해 새 세대가 생겨도 무효화 전 세션은 되살아나지 않는다")
	void keepsInvalidatedSessionsDeadAfterNextLogin() {
		sessions.save("before-invalidation", 10L);
		sessions.invalidateAll(10L);

		sessions.save("after-invalidation", 10L);

		assertThat(sessions.touch("before-invalidation")).isEmpty();
		assertThat(sessions.touch("after-invalidation")).contains(10L);
	}

	@Test
	@DisplayName("세션 삭제는 그 세션만 무효로 하고 같은 회원의 다른 세션은 그대로다")
	void deletesOnlyOneSession() {
		sessions.save("session-1", 10L);
		sessions.save("session-2", 10L);

		sessions.delete("session-1");

		assertThat(redis.hasKey("AUTH_SESSION:session-1")).isFalse();
		assertThat(sessions.touch("session-1")).isEmpty();
		assertThat(sessions.touch("session-2")).contains(10L);
	}

	@Test
	@DisplayName("없는 세션과 이전 형식(SESSION:·MEMBER_SESSION_ACTIVE:)의 세션은 무효다")
	void rejectsUnknownAndPreviousFormatSessions() {
		redis.opsForValue().set("SESSION:previous-format", "10");
		redis.opsForValue().set("MEMBER_SESSION_ACTIVE:10", "true");

		assertThat(sessions.touch("previous-format")).isEmpty();
		assertThat(sessions.touch("unknown")).isEmpty();
	}

	static final class AdjustableClock extends Clock {
		private final AtomicReference<Instant> instant;

		private AdjustableClock(Instant instant) {
			this.instant = new AtomicReference<>(instant);
		}

		void set(Instant instant) {
			this.instant.set(instant);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return Clock.fixed(instant(), zone);
		}

		@Override
		public Instant instant() {
			return instant.get();
		}
	}
}
