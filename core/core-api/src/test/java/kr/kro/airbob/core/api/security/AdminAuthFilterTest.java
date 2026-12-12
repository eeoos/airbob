package kr.kro.airbob.core.api.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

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
	private final AdminAuthFilter filter = new AdminAuthFilter(memberServiceProvider, objectMapper);

	@AfterEach
	void tearDown() {
		UserContext.clear();
	}

	@Test
	@DisplayName("활성 ADMIN이면 필터 체인에 넘긴다")
	void passesActiveAdmin() throws Exception {
		UserContext.set(new UserInfo(1L));
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.isActiveAdmin(1L)).willReturn(true);
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/common-code-groups");
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, new MockHttpServletResponse(), chain);

		assertThat(chain.getRequest()).isSameAs(request);
	}

	@Test
	@DisplayName("활성 ADMIN이 아니면(일반 회원, 비활성 관리자, 없는 회원) 403(M006) 본문으로 거절하고 체인에 넘기지 않는다")
	void rejectsMemberWhoIsNotActiveAdmin() throws Exception {
		UserContext.set(new UserInfo(1L));
		given(memberServiceProvider.getObject()).willReturn(memberService);
		given(memberService.isActiveAdmin(1L)).willReturn(false);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest("DELETE", "/api/v1/admin/members/1/role"), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertForbidden(response);
	}

	@Test
	@DisplayName("인증 컨텍스트가 없으면 회원 조회 없이 403(M006)으로 거절한다")
	void rejectsRequestWithoutUserContext() throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/admin/coupons"), response, chain);

		assertThat(chain.getRequest()).isNull();
		assertForbidden(response);
		then(memberServiceProvider).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("회원 서비스는 필터를 만들 때가 아니라 요청 때 찾는다")
	void looksUpMemberServiceOnlyWhenRequestArrives() {
		new AdminAuthFilter(memberServiceProvider, objectMapper);

		then(memberServiceProvider).shouldHaveNoInteractions();
	}

	private void assertForbidden(MockHttpServletResponse response) throws Exception {
		assertThat(response.getStatus()).isEqualTo(403);
		assertThat(objectMapper.readTree(response.getContentAsString()))
			.isEqualTo(objectMapper.readTree("""
				{"result":"ERROR","data":null,"error":{"code":"M006","message":"%s","data":null}}
				""".formatted(ErrorType.ADMIN_ACCESS_DENIED.getMessage())));
	}
}
