package kr.kro.airbob.core.domain.auth;

import java.util.UUID;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuthService {

	// 없는 이메일에도 비밀번호 해시 비교를 한 번 실행할 때 쓰는 회원, 무작위 값의 해시라 맞는 비밀번호 없음
	// 비교를 건너뛰면 응답이 수십 ms 빨라 계정 존재가 드러남
	private static final Member UNKNOWN_MEMBER = Member.builder()
		.password(Member.hashPassword(UUID.randomUUID().toString()))
		.build();

	private final MemberReader memberReader;
	private final SessionWriter sessionWriter;

	/**
	 * 로그인, 새 세션 ID 반환
	 * 이 메서드는 트랜잭션 없이 단계마다 따로 읽고 씀, 세션 저장소가 늦어도 회원 행 잠금과 DB 연결을 쥐지 않음
	 * 비밀번호 확인 뒤 세션을 저장하고 MySQL을 다시 읽어, 그사이 활성이 아니게 되었거나 비밀번호가 바뀌었으면 새 세션을 지우고 거절
	 * 재확인은 짧은 트랜잭션의 FOR SHARE 조회라 커밋 전인 회원 변경(탈퇴하며 세션을 무효화하는 중 등)의 결과를 기다려 봄
	 * 성공하면 요청에 실려 온 이전 세션(presentedSessionId, 없으면 null)을 무효화, 거절하면 그대로 둠
	 * 이전 세션 삭제 중 세션 저장소 오류면 삭제가 이미 적용되었을 수 있음
	 */
	public String login(String email, String password, String presentedSessionId) {
		// 없는 이메일, 활성이 아닌 회원, 틀린 비밀번호를 같은 오류로 거절해 계정 존재를 드러내지 않음
		Member member = memberReader.findActiveByEmail(email).orElse(UNKNOWN_MEMBER);
		if (!member.matchesPassword(password)) {
			throw new CoreException(ErrorType.INVALID_PASSWORD);
		}

		String sessionId = sessionWriter.create(member.getId());
		if (!memberReader.hasActivePasswordHash(member.getId(), member.getPassword())) {
			sessionWriter.delete(sessionId);
			throw new CoreException(ErrorType.INVALID_PASSWORD);
		}

		if (presentedSessionId != null) {
			sessionWriter.delete(presentedSessionId);
		}
		return sessionId;
	}

	public void logout(String sessionId) {
		sessionWriter.delete(sessionId);
	}

}
