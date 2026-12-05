package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.BDDMockito.*;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("관리자 인가 인터셉터 단위 테스트")
class AdminAuthInterceptorTest {

	private final MemberService memberService = mock(MemberService.class);
	private final AdminAuthInterceptor interceptor = new AdminAuthInterceptor(memberService);

	@AfterEach
	void tearDown() {
		UserContext.clear();
	}

	@Test
	@DisplayName("ADMIN 회원이면 통과한다")
	void adminPasses() {
		UserContext.set(new UserInfo(1L));
		given(memberService.isActiveAdmin(1L)).willReturn(true);

		assertThat(interceptor.preHandle(null, null, new Object())).isTrue();
	}

	@Test
	@DisplayName("일반 회원이면 403(ADMIN_ACCESS_DENIED)")
	void memberRejected() {
		UserContext.set(new UserInfo(1L));
		given(memberService.isActiveAdmin(1L)).willReturn(false);

		assertThatThrownBy(() -> interceptor.preHandle(null, null, new Object()))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ADMIN_ACCESS_DENIED));
	}

	@Test
	@DisplayName("비활성 관리자면 403(ADMIN_ACCESS_DENIED)")
	void inactiveAdminRejected() {
		UserContext.set(new UserInfo(1L));
		given(memberService.isActiveAdmin(1L)).willReturn(false);

		assertThatThrownBy(() -> interceptor.preHandle(null, null, new Object()))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ADMIN_ACCESS_DENIED));
	}

	@Test
	@DisplayName("인증 컨텍스트가 없으면 거부한다")
	void noContextRejected() {
		assertThatThrownBy(() -> interceptor.preHandle(null, null, new Object()))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ADMIN_ACCESS_DENIED));
	}

	@Test
	@DisplayName("회원을 찾을 수 없으면 거부한다")
	void memberNotFoundRejected() {
		UserContext.set(new UserInfo(99L));
		given(memberService.isActiveAdmin(99L)).willReturn(false);

		assertThatThrownBy(() -> interceptor.preHandle(null, null, new Object()))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ADMIN_ACCESS_DENIED));
	}
}
