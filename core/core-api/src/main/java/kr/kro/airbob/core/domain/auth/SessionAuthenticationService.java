package kr.kro.airbob.core.domain.auth;

import java.util.Optional;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

/** 요청의 세션 ID로 로그인한 회원 확인 */
@Service
@RequiredArgsConstructor
public class SessionAuthenticationService {

	private final SessionReader sessionReader;

	/**
	 * 세션의 회원 ID, 확인한 세션은 유휴 수명을 다시 셈
	 * 세션이 없거나 무효화되었거나 수명이 지났으면 비어 있음
	 * 세션 저장소 오류는 그대로 던짐
	 */
	public Optional<Long> authenticate(String sessionId) {
		return sessionReader.findActiveMemberId(sessionId);
	}
}
