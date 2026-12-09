package kr.kro.airbob.core.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.redisson.config.Config;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializer;

class RedisConfigurationTest {

	@Test
	@DisplayName("반복 실행하는 Lua의 스크립트 캐시 설정은 Redis 연결 없이 검증한다")
	void createsScriptCacheEnabledConfigWithoutRedisConnection() {
		Config config = new RedisConfiguration().redissonConfig("unreachable.invalid", 1);

		assertThat(config.isUseScriptCache()).isTrue();
	}

	@ParameterizedTest(name = "{1}")
	@MethodSource("storedSessionValues")
	@DisplayName("세션 값은 배포 전 Jackson 2 직렬화기와 같은 바이트로 쓰고 그 바이트를 읽는다")
	@SuppressWarnings("unchecked")
	void writesAndReadsSessionValuesWithStoredBytes(Object value, String storedJson, Object readBack) {
		RedisSerializer<Object> serializer = (RedisSerializer<Object>)new RedisConfiguration()
			.redisTemplate(mock(RedisConnectionFactory.class))
			.getValueSerializer();

		assertThat(new String(serializer.serialize(value), StandardCharsets.UTF_8)).isEqualTo(storedJson);
		assertThat(serializer.deserialize(storedJson.getBytes(StandardCharsets.UTF_8))).isEqualTo(readBack);
	}

	// 2026-12-09 GenericJackson2JsonRedisSerializer가 쓰던 바이트, 회원 ID·활성 표시·세션 ID만 저장
	// 작은 회원 ID는 Integer로 읽히고 SessionRedisRepository가 Number로 받음(Jackson 2 때도 같음)
	static Stream<Arguments> storedSessionValues() {
		return Stream.of(
			Arguments.of(203L, "203", 203),
			Arguments.of(9_000_000_000L, "9000000000", 9_000_000_000L),
			Arguments.of(Boolean.TRUE, "true", Boolean.TRUE),
			Arguments.of("0f8e6b1c-2d3a-4b5c-9d7e-1a2b3c4d5e6f", "\"0f8e6b1c-2d3a-4b5c-9d7e-1a2b3c4d5e6f\"",
				"0f8e6b1c-2d3a-4b5c-9d7e-1a2b3c4d5e6f"));
	}
}
