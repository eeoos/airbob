package kr.kro.airbob.core.api.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import tools.jackson.databind.json.JsonMapper;

@Configuration
public class RedisConfiguration {

	@Bean
	public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory factory) {
		RedisTemplate<String, Object> template = new RedisTemplate<>();
		template.setConnectionFactory(factory);
		template.setKeySerializer(new StringRedisSerializer());
		// 세션 값은 회원 ID·불리언 같은 스칼라뿐이라 타입 정보 없이 저장, Jackson 2 직렬화기가 쓰던 값과 같은 바이트
		template.setValueSerializer(
			GenericJacksonJsonRedisSerializer.builder(JsonMapper::builderWithJackson2Defaults).build());
		return template;
	}
}
