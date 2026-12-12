package kr.kro.airbob.core.domain.auth;

import org.springframework.stereotype.Service;

import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuthService {

	private final MemberReader memberReader;
	private final SessionIssuer sessionIssuer;
	private final SessionWriter sessionWriter;

	public String login(String email, String password) {
		// 없는 이메일, 활성이 아닌 회원, 틀린 비밀번호를 같은 오류로 거절해 계정 존재를 드러내지 않음
		Member member = memberReader.findActiveByEmail(email)
			.filter(found -> found.matchesPassword(password))
			.orElseThrow(() -> new CoreException(ErrorType.INVALID_PASSWORD));

		return sessionIssuer.issue(member.getId(), member.getPassword());
	}

	public void logout(String sessionId) {
		sessionWriter.delete(sessionId);
	}

}
