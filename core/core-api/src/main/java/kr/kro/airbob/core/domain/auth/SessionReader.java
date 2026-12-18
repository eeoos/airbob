package kr.kro.airbob.core.domain.auth;

import java.util.Optional;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.auth.repository.SessionRedisRepository;
import lombok.RequiredArgsConstructor;

/**
 * 세션 조회 구현 컴포넌트
 * 세션 저장 형식은 SessionRedisRepository만 앎
 */
@Component
@RequiredArgsConstructor
public class SessionReader {

	private final SessionRedisRepository sessionRedisRepository;

	/**
	 * 유효한 세션의 회원 ID, 확인과 함께 마지막 사용 시각을 갱신해 유휴 수명을 다시 셈
	 * 세션이 없거나 무효화되었거나 수명이 지났으면 비어 있음
	 * 세션 저장소 오류는 그대로 던짐, 경로에 따른 처리는 호출자 몫
	 */
	public Optional<Long> findActiveMemberId(String sessionId) {
		return sessionRedisRepository.touch(sessionId);
	}
}
