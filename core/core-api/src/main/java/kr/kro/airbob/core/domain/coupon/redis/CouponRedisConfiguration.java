package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.Delay;

/**
 * 쿠폰 전용 Redis 클라이언트 구성
 * 처음 쓸 때 연결해, Redis가 없어도 앱은 뜨고 발급만 멈춤
 */
@Configuration
public class CouponRedisConfiguration {

	private static final Duration MAX_RECONNECT_DELAY = Duration.ofSeconds(1);

	@Bean(destroyMethod = "destroy")
	CouponRedisClient couponRedisClient(CouponRedisProperties properties) {
		return new CouponRedisClient(
			new RedisStandaloneConfiguration(properties.host(), properties.port()),
			createLettuceClientConfiguration(properties), properties.connectTimeout());
	}

	private static LettuceClientConfiguration createLettuceClientConfiguration(CouponRedisProperties properties) {
		ClientOptions clientOptions = ClientOptions.builder()
			.socketOptions(SocketOptions.builder().connectTimeout(properties.connectTimeout()).build())
			// 끊긴 동안의 명령은 쌓지 않고 거절, 답을 못 받은 명령도 끊기는 순간 실패로 끝내 재전송하지 않음
			.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
			.build();
		return LettuceClientConfiguration.builder()
			.clientResources(createClientResources())
			.clientOptions(clientOptions)
			.commandTimeout(properties.commandTimeout())
			.shutdownQuietPeriod(Duration.ZERO)
			.shutdownTimeout(Duration.ZERO)
			.build();
	}

	// 기본 상한 30초면 Redis가 살아난 뒤에도 그만큼 발급이 더 멈춤
	// 빈으로 두면 일반 Redis 클라이언트도 이 설정을 쓰므로 CouponRedisClient가 갖고 닫음
	private static ClientResources createClientResources() {
		return ClientResources.builder()
			.reconnectDelay(Delay.exponential(Duration.ZERO, MAX_RECONNECT_DELAY, 2, TimeUnit.MILLISECONDS))
			.build();
	}
}
