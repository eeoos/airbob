package kr.kro.airbob.core.domain.auth;

import java.util.UUID;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import lombok.RequiredArgsConstructor;

/**
 * 세션 변경 구현 컴포넌트
 */
@Component
@RequiredArgsConstructor
public class SessionWriter {

	private final SessionRedisRepository sessionRedisRepository;

	/** 회원의 새 세션을 저장하고 세션 ID 반환 */
	public String create(Long memberId) {
		String sessionId = UUID.randomUUID().toString();
		sessionRedisRepository.save(sessionId, memberId);
		return sessionId;
	}

	public void delete(String sessionId) {
		sessionRedisRepository.delete(sessionId);
	}
}
