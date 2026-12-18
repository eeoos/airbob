package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.servlet.FilterChain;
import kr.kro.airbob.core.domain.member.MemberRole;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("관리자 인가 필터 단위 테스트")
class AdminAuthFilterTest {

	private final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();
	private final MemberService memberService = mock(MemberService.class);
	@SuppressWarnings("unchecked")
	private final ObjectProvider<MemberService> memberServiceProvider = mock(ObjectProvider.class);
	@SuppressWarnings("unchecked")
	private final ObjectProvider<HandlerExceptionResolver> resolverProvider = mock(ObjectProvider.class);
	private final AdminAuthFilter filter = new AdminAuthFilter(memberServiceProvider, resolverProvider, objectMapper);

	private final Logger filterLogger = (Logger)LoggerFactory.getLogger(AdminAuthFilter.class);
	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	@BeforeEach
	void attachLogs() {
		logs.start();
		filterLogger.addAppender(logs);
	}

	@AfterEach
	void tearDown() {
		filterLogger.detachAppender(logs);
		UserContext.clear();
	}

	@Test
	@DisplayName("활성 ADMIN이면 필터 체인에 넘긴다")
	void passesActiveAdmin() throws Exception {
		UserContext.set(new UserInfo(1L));
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.getActiveRole(1L)).willReturn(Optional.of(MemberRole.ADMIN));
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/common-code-groups");
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isSameAs(request);
		assertThat(logs.list).isEmpty();
	}

	@Test
	@DisplayName("활성 일반 회원이면 403(M006) 본문으로 거절하고 체인에 넘기지 않는다")
	void rejectsActiveMemberWhoIsNotAdmin() throws Exception {
		UserContext.set(new UserInfo(1L));
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.getActiveRole(1L)).willReturn(Optional.of(MemberRole.MEMBER));
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest("DELETE", "/api/v1/admin/members/1/role"), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertForbidden(response);
		assertSingleDeniedLog();
	}

	@Test
	@DisplayName("세션 회원이 없거나 활성이 아니면(관리자였어도) 401(M004) 본문으로 거절하고 체인에 넘기지 않는다")
	void rejectsSessionMemberWhoIsNotActive() throws Exception {
		UserContext.set(new UserInfo(1L));
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.getActiveRole(1L)).willReturn(Optional.empty());
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/admin/common-code-groups"), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(401);
		assertThat(objectMapper.readTree(response.getContentAsString()))
			.isEqualTo(objectMapper.readTree("""
				{"result":"ERROR","data":null,"error":{"code":"M004","message":"%s","data":null}}
				""".formatted(ErrorType.UNAUTHORIZED_ACCESS.getMessage())));
		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains("admin access denied (401)");
		});
	}

	@Test
	@DisplayName("인증 컨텍스트가 없으면 회원 조회 없이 403(M006)으로 거절한다")
	void rejectsRequestWithoutUserContext() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/admin/coupons"), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertForbidden(response);
		assertSingleDeniedLog();
		then(memberServiceProvider).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("역할 조회에서 난 예외는 MVC 공통 예외 처리기로 넘기고 체인에 넘기지 않는다")
	void delegatesRoleLookupFailureToExceptionResolver() throws Exception {
		UserContext.set(new UserInfo(1L));
		IllegalStateException failure = new IllegalStateException("database down");
		HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.getActiveRole(1L)).willThrow(failure);
		given(resolverProvider.getObject()).willReturn(resolver);
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/coupons");
		MockHttpServletResponse response = new MockHttpServletResponse();
		given(resolver.resolveException(request, response, null, failure)).willReturn(new ModelAndView());
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		then(resolver).should().resolveException(request, response, null, failure);
		assertThat(chain.getRequest()).isNull();
		assertThat(logs.list).isEmpty();
	}

	@Test
	@DisplayName("예외 처리기가 처리하지 못한 역할 조회 예외는 그대로 다시 던진다")
	void rethrowsRoleLookupFailureWhenResolverDoesNotHandleIt() {
		UserContext.set(new UserInfo(1L));
		IllegalStateException failure = new IllegalStateException("database down");
		HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.getActiveRole(1L)).willThrow(failure);
		given(resolverProvider.getObject()).willReturn(resolver);

		assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/admin/coupons"),
			new MockHttpServletResponse(), new MockFilterChain()))
			.isSameAs(failure);
	}

	@Test
	@DisplayName("활성 관리자의 요청이 필터를 지난 뒤 난 예외는 예외 처리기를 거치지 않고 그대로 전파한다")
	void propagatesDownstreamFailureWithoutExceptionResolver() {
		UserContext.set(new UserInfo(1L));
		IllegalStateException downstream = new IllegalStateException("handler failed");
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.getActiveRole(1L)).willReturn(Optional.of(MemberRole.ADMIN));
		FilterChain failingChain = (request, response) -> {
			throw downstream;
		};

		assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/admin/coupons"),
			new MockHttpServletResponse(), failingChain))
			.isSameAs(downstream);
		then(resolverProvider).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("회원 서비스와 예외 처리기는 필터를 만들 때가 아니라 요청 때 찾는다")
	void looksUpDependenciesOnlyWhenRequestArrives() {
		new AdminAuthFilter(memberServiceProvider, resolverProvider, objectMapper);

		then(memberServiceProvider).shouldHaveNoInteractions();
		then(resolverProvider).shouldHaveNoInteractions();
	}

	// 공통 예외 처리가 인터셉터의 403을 남기던 것처럼 INFO 한 줄, 스택 트레이스 없음
	private void assertSingleDeniedLog() {
		assertThat(logs.list).singleElement().satisfies(event -> {
			assertThat(event.getLevel()).isEqualTo(Level.INFO);
			assertThat(event.getFormattedMessage()).contains("admin access denied (403)");
			assertThat(event.getThrowableProxy()).isNull();
		});
	}

	private void assertForbidden(MockHttpServletResponse response) throws Exception {
		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(objectMapper.readTree(response.getContentAsString()))
			.isEqualTo(objectMapper.readTree("""
				{"result":"ERROR","data":null,"error":{"code":"M006","message":"%s","data":null}}
				""".formatted(ErrorType.ADMIN_ACCESS_DENIED.getMessage())));
	}
}
