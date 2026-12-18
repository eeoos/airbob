package kr.kro.airbob.core.domain.auth;

import java.time.Duration;

/**
 * 로그인 세션 수명
 * 마지막 요청 뒤 1시간 동안 요청이 없거나 발급 뒤 12시간이 지나면 무효
 * 서버 세션과 세션 쿠키가 같은 값을 씀
 */
public final class SessionLifetime {

	public static final Duration IDLE_TIMEOUT = Duration.ofHours(1);
	public static final Duration ABSOLUTE_TIMEOUT = Duration.ofHours(12);

	private SessionLifetime() {}
}
