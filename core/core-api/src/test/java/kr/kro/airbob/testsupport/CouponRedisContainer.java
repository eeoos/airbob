package kr.kro.airbob.testsupport;

import java.io.IOException;
import java.time.Duration;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Tag;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import kr.kro.airbob.core.domain.coupon.redis.CouponRedisProperties;

/**
 * compose와 같은 설정의 쿠폰 전용 Redis 컨테이너
 * 공유 Redis(SharedContainers.REDIS)와 저장 방식·메모리 정책이 달라 따로 둠
 * 스크립트 판정을 보는 테스트는 shared()를 함께 쓰고, Redis를 멈추거나 죽이거나 메모리를 채우는 테스트는 자기 컨테이너를 만들어 닫음
 * 셸이 Redis를 다시 띄우므로 Redis만 죽여도 컨테이너와 포트, 디스크의 데이터는 그대로
 */
@Tag("context")
public final class CouponRedisContainer extends GenericContainer<CouponRedisContainer> {

	private static final int REDIS_PORT = 6379;
	private static final String STOP_FLAG = "/tmp/redis-stopped";
	private static final String START_LOOP = "while true; do [ -e " + STOP_FLAG + " ] || redis-server --save '' "
		+ "--appendonly yes --appendfsync always --maxmemory 256mb --maxmemory-policy noeviction; sleep 0.05; done";

	public CouponRedisContainer() {
		super(DockerImageName.parse("redis:7.2-alpine"));
		withExposedPorts(REDIS_PORT);
		withCommand("sh", "-c", START_LOOP);
		waitingFor(Wait.forSuccessfulCommand("redis-cli ping | grep -q PONG"));
	}

	/**
	 * 한 번의 테스트 실행(JVM)에서 함께 쓰는 컨테이너, 처음 부를 때 시작
	 */
	public static CouponRedisContainer shared() {
		return Shared.INSTANCE;
	}

	/**
	 * 운영과 같은 제한 시간(연결 1초, 명령 2초)의 접속 정보
	 */
	public CouponRedisProperties properties() {
		return new CouponRedisProperties(getHost(), getMappedPort(REDIS_PORT), Duration.ofSeconds(1),
			Duration.ofSeconds(2));
	}

	public String redisCli(String... args) {
		String[] command = new String[args.length + 1];
		command[0] = "redis-cli";
		System.arraycopy(args, 0, command, 1, args.length);
		return run(command).trim();
	}

	/**
	 * 강제 종료한 뒤 startRedis를 부를 때까지 멈춘 채 유지
	 */
	public void killRedis() {
		run("sh", "-c", "touch " + STOP_FLAG + " && pkill -9 redis-server");
	}

	public void startRedis() {
		run("rm", "-f", STOP_FLAG);
		awaitRedis();
	}

	/**
	 * 강제 종료하고 바로 다시 띄움
	 */
	public void restartRedisAbruptly() {
		run("pkill", "-9", "redis-server");
		awaitRedis();
	}

	/**
	 * 연결은 받지만 답하지 않는 상태, resumeRedis로 풀면 밀린 명령을 이어서 실행
	 */
	public void freezeRedis() {
		run("pkill", "-STOP", "redis-server");
	}

	public void resumeRedis() {
		run("pkill", "-CONT", "redis-server");
	}

	private void awaitRedis() {
		Awaitility.await().atMost(Duration.ofSeconds(10)).pollInterval(Duration.ofMillis(20))
			.until(() -> "PONG".equals(execute("redis-cli", "ping").getStdout().trim()));
	}

	private String run(String... command) {
		ExecResult result = execute(command);
		if (result.getExitCode() != 0) {
			throw new IllegalStateException("Command failed in the coupon Redis container: "
				+ String.join(" ", command) + "\n" + result.getStderr());
		}
		return result.getStdout();
	}

	private ExecResult execute(String... command) {
		try {
			return execInContainer(command);
		} catch (IOException exception) {
			throw new IllegalStateException("Failed to run a command in the coupon Redis container", exception);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while running a command in the coupon Redis container",
				exception);
		}
	}

	private static final class Shared {

		private static final CouponRedisContainer INSTANCE = new CouponRedisContainer();

		static {
			INSTANCE.start();
		}
	}
}
