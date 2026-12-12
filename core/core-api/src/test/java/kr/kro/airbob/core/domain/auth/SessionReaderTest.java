package kr.kro.airbob.core.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willThrow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
@DisplayName("세션 조회")
class SessionReaderTest {

	@Mock
	private SessionRedisRepository sessionRedisRepository;

	@Test
	@DisplayName("세션 값을 읽지 못하면 비인증으로 처리하고 로그에 세션 ID를 남기지 않는다")
	void treatsUnreadableSessionAsAnonymousWithoutLoggingSessionId(CapturedOutput output) {
		willThrow(new IllegalStateException("redis unavailable"))
			.given(sessionRedisRepository).getMemberIdBySession("secret-session-id");

		assertThat(new SessionReader(sessionRedisRepository).findActiveMemberId("secret-session-id")).isEmpty();

		assertThat(output).contains("redis unavailable").doesNotContain("secret-session-id");
	}
}
