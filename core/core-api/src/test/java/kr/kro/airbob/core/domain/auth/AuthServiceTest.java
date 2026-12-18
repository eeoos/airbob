package kr.kro.airbob.core.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mindrot.jbcrypt.BCrypt;
import org.mockito.InOrder;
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
	private static final String VERIFIED_HASH = BCrypt.hashpw("password1", BCrypt.gensalt(4));

	@Mock
	private MemberRepository memberRepository;
	@Mock
	private SessionWriter sessionWriter;

	@Test
	void loginAcceptsBCryptPasswordHash() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", BCrypt.hashpw("password1", BCrypt.gensalt()));
		given(memberRepository.findByEmailAndStatus("guest@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.of(member));
		given(sessionWriter.create(1L)).willReturn("session-1");
		given(memberRepository.findPasswordByIdAndStatusForShare(1L, MemberStatus.ACTIVE))
			.willReturn(Optional.of(member.getPassword()));

		String sessionId = authService.login("guest@airbob.test", "password1", null);

		assertThat(sessionId).isEqualTo("session-1");
		then(sessionWriter).should().create(1L);
		then(sessionWriter).shouldHaveNoMoreInteractions();
	}

	@Test
	@DisplayName("로그인에 성공하면 요청에 실려 온 이전 세션을 새 세션을 만든 뒤 무효화한다")
	void loginRevokesPresentedSessionAfterSuccess() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", BCrypt.hashpw("password1", BCrypt.gensalt(4)));
		given(memberRepository.findByEmailAndStatus("guest@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.of(member));
		given(sessionWriter.create(1L)).willReturn("new-session");
		given(memberRepository.findPasswordByIdAndStatusForShare(1L, MemberStatus.ACTIVE))
			.willReturn(Optional.of(member.getPassword()));

		assertThat(authService.login("guest@airbob.test", "password1", "presented-session"))
			.isEqualTo("new-session");

		InOrder order = inOrder(sessionWriter);
		then(sessionWriter).should(order).create(1L);
		then(sessionWriter).should(order).delete("presented-session");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changedMembers")
	@DisplayName("세션을 저장한 뒤 다시 읽은 회원이 활성이 아니거나 비밀번호 해시가 바뀌었으면 새 세션을 지우고 M003으로 거절하며 이전 세션은 그대로 둔다")
	void loginDeletesNewSessionWhenMemberChangedMeanwhile(String situation, Optional<String> currentHash) {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", VERIFIED_HASH);
		given(memberRepository.findByEmailAndStatus("guest@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.of(member));
		given(sessionWriter.create(1L)).willReturn("new-session");
		given(memberRepository.findPasswordByIdAndStatusForShare(1L, MemberStatus.ACTIVE)).willReturn(currentHash);

		assertThatThrownBy(() -> authService.login("guest@airbob.test", "password1", "presented-session"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_PASSWORD));

		then(sessionWriter).should().delete("new-session");
		then(sessionWriter).should(never()).delete("presented-session");
	}

	static Stream<Arguments> changedMembers() {
		return Stream.of(
			Arguments.of("활성이 아니게 됨", Optional.empty()),
			Arguments.of("비밀번호가 바뀜", Optional.of(BCrypt.hashpw("password2", BCrypt.gensalt(4)))));
	}

	@Test
	void loginRejectsPlaintextStoredPasswordWithoutFallback() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", "password1");
		given(memberRepository.findByEmailAndStatus("guest@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.of(member));

		assertThatThrownBy(() -> authService.login("guest@airbob.test", "password1", "presented-session"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_PASSWORD));
		then(sessionWriter).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("없는 이메일과 활성이 아닌 회원은 비밀번호 불일치와 같은 INVALID_PASSWORD(M003)로 거절한다")
	void loginRejectsUnknownOrInactiveMemberLikeWrongPassword() {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionWriter);
		given(memberRepository.findByEmailAndStatus("nobody@airbob.test", MemberStatus.ACTIVE))
			.willReturn(Optional.empty());

		assertThatThrownBy(() -> authService.login("nobody@airbob.test", "password1", "presented-session"))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.INVALID_PASSWORD));
		then(sessionWriter).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(strings = {"guest@airbob.test", "nobody@airbob.test"})
	@DisplayName("틀린 비밀번호와 없는 이메일 모두 비밀번호 해시 비교를 한 번 실행해 응답 시간으로 계정 존재를 드러내지 않는다")
	void loginComparesPasswordHashOnceRegardlessOfMemberExistence(String email) {
		AuthService authService = new AuthService(new MemberReader(memberRepository), sessionWriter);
		Member member = activeMember(1L, "guest@airbob.test", BCrypt.hashpw("password1", BCrypt.gensalt()));
		given(memberRepository.findByEmailAndStatus(email, MemberStatus.ACTIVE))
			.willReturn(Optional.of(member).filter(found -> found.getEmail().equals(email)));

		try (MockedStatic<BCrypt> bcrypt = mockStatic(BCrypt.class, CALLS_REAL_METHODS)) {
			assertThatThrownBy(() -> authService.login(email, "wrong-password", null))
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
