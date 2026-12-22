package kr.kro.airbob.core.domain.coupon.redis;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.SocketOptions;

/**
 * 쿠폰 전용 Redis 클라이언트 구성
 * 처음 쓸 때 연결해, Redis가 없어도 앱은 뜨고 발급만 멈춤
 */
@Configuration
public class CouponRedisConfiguration {

	@Bean(destroyMethod = "destroy")
	CouponRedisClient couponRedisClient(CouponRedisProperties properties) {
		return new CouponRedisClient(
			new RedisStandaloneConfiguration(properties.host(), properties.port()),
			lettuceClientConfiguration(properties));
	}

	private static LettuceClientConfiguration lettuceClientConfiguration(CouponRedisProperties properties) {
		ClientOptions clientOptions = ClientOptions.builder()
			.socketOptions(SocketOptions.builder().connectTimeout(properties.connectTimeout()).build())
			// 끊긴 동안의 명령은 쌓지 않고 거절, 답을 못 받은 명령도 끊기는 순간 실패로 끝내 재전송하지 않음
			.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
			// 소켓에 쓰지 못한 명령도 다시 쓰지 않음(true는 다시 쓰기에서 제외)
			.replayFilter(command -> true)
			.build();
		return LettuceClientConfiguration.builder()
			.clientOptions(clientOptions)
			.commandTimeout(properties.commandTimeout())
			.shutdownQuietPeriod(Duration.ZERO)
			.shutdownTimeout(Duration.ZERO)
			.build();
	}
}
