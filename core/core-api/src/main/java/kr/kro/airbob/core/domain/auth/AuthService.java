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
	private final SessionIssuer sessionIssuer;
	private final SessionWriter sessionWriter;

	public String login(String email, String password) {
		// 없는 이메일, 활성이 아닌 회원, 틀린 비밀번호를 같은 오류로 거절해 계정 존재를 드러내지 않음
		Member member = memberReader.findActiveByEmail(email).orElse(UNKNOWN_MEMBER);
		if (!member.matchesPassword(password)) {
			throw new CoreException(ErrorType.INVALID_PASSWORD);
		}

		return sessionIssuer.issue(member.getId(), member.getPassword());
	}

	public void logout(String sessionId) {
		sessionWriter.delete(sessionId);
	}

}
