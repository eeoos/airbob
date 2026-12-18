package kr.kro.airbob.core.domain.member.port;

/**
 * 회원의 모든 로그인 세션 무효화 포트
 * 회원 행을 잠그거나 바꾼 뒤 호출, 로그인 재확인은 회원 행의 커밋 전 변경만 기다리므로 행을 건드리기 전에 부르면 그 사이 로그인한 세션이 남음
 */
public interface SessionInvalidator {
	void invalidateAll(Long memberId);
}
