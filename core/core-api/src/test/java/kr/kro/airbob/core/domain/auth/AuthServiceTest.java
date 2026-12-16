package kr.kro.airbob.core.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mindrot.jbcrypt.BCrypt;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.MemberReader;
import kr.kro.airbob.core.domain.member.MemberStatus;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {
	@Mock
	private MemberRepository memberRepository;
	@Mock
	private SessionIssuer sessionIssuer;
	@Mock
	private SessionWriter sessionWriter;

	@Test
	void loginAcceptsBCryptPasswordHash() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionIssuer, sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", BCrypt.hashpw("password1", BCrypt.gensalt()));
		given(memberRepository.findByEmailAndStatus("guest@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.of(member));
		given(sessionIssuer.issue(1L, member.getPassword())).willReturn("session-1");

		String sessionId = authService.login("guest@airbob.test", "password1");

		assertThat(sessionId).isNotBlank();
		assertThat(sessionId).isEqualTo("session-1");
		then(sessionIssuer).should().issue(1L, member.getPassword());
	}

	@Test
	void loginRejectsPlaintextStoredPasswordWithoutFallback() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionIssuer, sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", "password1");
		given(memberRepository.findByEmailAndStatus("guest@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.of(member));

		assertThatThrownBy(() -> authService.login("guest@airbob.test", "password1"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_PASSWORD));
		then(sessionIssuer).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("없는 이메일과 활성이 아닌 회원은 비밀번호 불일치와 같은 INVALID_PASSWORD(M003)로 거절한다")
	void loginRejectsUnknownOrInactiveMemberLikeWrongPassword() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionIssuer, sessionWriter);
		given(memberRepository.findByEmailAndStatus("nobody@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.login("nobody@airbob.test", "password1"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_PASSWORD));
		then(sessionIssuer).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"guest@airbob.test", "nobody@airbob.test"})
	@DisplayName("틀린 비밀번호와 없는 이메일 모두 비밀번호 해시 비교를 한 번 실행해 응답 시간으로 계정 존재를 드러내지 않는다")
	void loginComparesPasswordHashOnceRegardlessOfMemberExistence(String email) {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionIssuer, sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", BCrypt.hashpw("password1", BCrypt.gensalt()));
		given(memberRepository.findByEmailAndStatus(email, MemberStatus.ACTIVE))
			.willReturn(Optional.of(member).filter(found -> found.getEmail().equals(email)));

		try (MockedStatic<BCrypt> bcrypt = mockStatic(BCrypt.class, CALLS_REAL_METHODS)) {
			assertThatThrownBy(() -> authService.login(email, "wrong-password"))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_PASSWORD));

			bcrypt.verify(() -> BCrypt.checkpw(eq("wrong-password"), startsWith("$2a$10$")), times(1));
		}
	}

	private Member activeMember(Long id, String email, String password) {
		return Member.builder()
			.id(id)
			.email(email)
			.password(password)
			.nickname("guest")
			.status(MemberStatus.ACTIVE)
			.build();
	}
}
