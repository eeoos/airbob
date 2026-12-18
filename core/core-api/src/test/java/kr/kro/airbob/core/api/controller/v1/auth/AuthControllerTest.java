package kr.kro.airbob.core.api.controller.v1.auth;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.cookies.CookieDocumentation.cookieWithName;
import static org.springframework.restdocs.cookies.CookieDocumentation.requestCookies;
import static org.springframework.restdocs.cookies.CookieDocumentation.responseCookies;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.test.web.servlet.ResultActions;

import jakarta.servlet.http.Cookie;
import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.auth.AuthService;
import kr.kro.airbob.core.domain.member.MemberProfile;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("인증 API")
class AuthControllerTest extends ControllerDocsTest {

	private static final String LOGIN = "/api/v1/auth/login";
	private static final String LOGOUT = "/api/v1/auth/logout";
	private static final String ME = "/api/v1/auth/me";
	private static final String CREDENTIALS = "{\"email\":\"docs@example.invalid\",\"password\":\"example-password\"}";

	@Autowired
	private AuthService authService;

	@Autowired
	private MemberService memberService;

	@Nested
	@DisplayName("로그인")
	class LoginTest {

		static Stream<Arguments> loginErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.INVALID_PASSWORD), ErrorType.INVALID_PASSWORD,
					"이메일에 해당하는 활성 회원이 없거나(없는 이메일, 탈퇴·휴면 회원) 비밀번호가 틀림. 계정 존재를 드러내지 않도록 같은 응답"));
		}

		@Test
		@DisplayName("활성 회원의 이메일과 비밀번호가 맞으면 HttpOnly·Secure·SameSite=Lax 세션 쿠키를 발급하고 data가 null인 성공으로 응답한다")
		void issuesHttpOnlySessionCookie() throws Exception {
			given(authService.login("docs@example.invalid", "example-password", null)).willReturn("issued-session");

			mockMvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andExpect(cookie().value("SESSION_ID", "issued-session"))
				.andExpect(cookie().httpOnly("SESSION_ID", true))
				.andExpect(cookie().secure("SESSION_ID", true))
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("; SameSite=Lax")))
				.andExpect(cookie().path("SESSION_ID", "/"))
				.andExpect(cookie().maxAge("SESSION_ID", 43200))
				.andDo(documentHandler(
					requestCookies(cookieWithName("SESSION_ID").optional()
						.description(
							"이미 가진 세션 ID. 로그인에 성공하면 이 세션을 무효화하고, 거절(401)되면 그대로 둠. 세션 저장소 오류(500)면 무효화되었을 수 있음")),
					requestFields(
						fieldWithPath("email").description("가입한 활성 회원의 이메일. 빈 값·공백만은 불가, 가입과 같은 이메일 형식(앞뒤 공백 불가)"),
						fieldWithPath("password").description("회원 비밀번호. 빈 값·공백만은 불가")),
					responseCookies(cookieWithName("SESSION_ID")
						.description("새 세션 ID. HttpOnly, Secure, SameSite=Lax, Path=/, "
							+ "Max-Age=43200(서버 세션의 최대 수명 12시간). 응답 본문에는 없음")),
					emptySuccessResponse()));
		}

		@Test
		@DisplayName("요청에 실려 온 세션 쿠키를 로그인에 넘겨 성공할 때 무효화하게 하고, 새 세션 쿠키로 바꾼다")
		void passesPresentedSessionToLogin() throws Exception {
			given(authService.login("docs@example.invalid", "example-password", "previous-session"))
				.willReturn("issued-session");

			mockMvc.perform(post(LOGIN).cookie(new Cookie("SESSION_ID", "previous-session"))
				.contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
				.andExpect(status().isOk())
				.andExpect(cookie().value("SESSION_ID", "issued-session"));

			then(authService).should().login("docs@example.invalid", "example-password", "previous-session");
		}

		@ParameterizedTest
		@ValueSource(strings = {"{}", "{\"email\":null,\"password\":\"example-password\"}",
			"{\"email\":\"\",\"password\":\"example-password\"}",
			"{\"email\":\"   \",\"password\":\"example-password\"}",
			"{\"email\":\"docs@example.invalid\"}", "{\"email\":\"docs@example.invalid\",\"password\":null}",
			"{\"email\":\"docs@example.invalid\",\"password\":\"\"}",
			"{\"email\":\"docs@example.invalid\",\"password\":\"   \"}"})
		@DisplayName("이메일이나 비밀번호가 없거나 공백뿐이면 세션 없이 400(C001)으로 거절한다")
		void rejectsMissingOrBlankCredentials(String body) throws Exception {
			ResultActions actions = mockMvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(body));

			documentError(actions, ErrorType.INVALID_INPUT_VALUE, "이메일이나 비밀번호가 없거나 공백뿐");
			actions.andExpect(cookie().doesNotExist("SESSION_ID"));
			then(authService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"invalid-email", "docs@", "@example.invalid", "docs@@example.invalid",
			"docs example@example.invalid", " docs@example.invalid", "docs@example.invalid ",
			" unknown@example.invalid", "\u00A0docs@example.invalid", "docs@example.invalid\u00A0"})
		@DisplayName("이메일이 가입과 같은 이메일 형식이 아니면(U+00A0 같은 유니코드 공백을 포함한 앞뒤 공백, 가입 여부와 무관) 회원을 찾지 않고 세션 없이 400(C001)과 email 항목으로 거절한다")
		void rejectsMalformedEmailBeforeAccountLookup(String email) throws Exception {
			ResultActions actions = mockMvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"example-password\"}"));

			documentError(actions.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("email")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("이메일 형식이 아닙니다."))),
				ErrorType.INVALID_INPUT_VALUE, "이메일이 이메일 형식이 아님");
			actions.andExpect(cookie().doesNotExist("SESSION_ID"));
			then(authService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("유효한 로그인 본문에 회원 ID 필드를 실으면 회원을 찾지 않고 세션 없이 400(C001)과 member_id 항목으로 거절한다")
		void rejectsMemberIdInBody() throws Exception {
			mockMvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"docs@example.invalid\",\"password\":\"example-password\",\"member_id\":8}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C001")))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("member_id")))
				.andExpect(cookie().doesNotExist("SESSION_ID"));

			then(authService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("비밀번호 검증 오류도 값을 돌려주지 않고 다른 필드와 같은 한국어 고정 사유로 답한다")
		void answersPasswordErrorsWithFixedReason() throws Exception {
			mockMvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"docs@example.invalid\",\"password\":\"   \"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.data[0].field").value(is("password")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("공백일 수 없습니다.")))
				.andExpect(jsonPath("$.error.data[0].value").doesNotExist());
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("loginErrors")
		@DisplayName("활성 회원이 없거나 비밀번호가 틀리면 모두 401(M003)로 세션 없이 응답한다")
		void rejectsUnknownMemberOrWrongPassword(CoreException error, ErrorType expected, String situation)
			throws Exception {
			willThrow(error).given(authService).login("docs@example.invalid", "example-password", null);

			ResultActions actions = mockMvc.perform(
				post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS));

			documentError(actions, expected, situation);
			actions.andExpect(cookie().doesNotExist("SESSION_ID"));
		}
	}

	@Nested
	@DisplayName("로그아웃")
	class LogoutTest {

		@Test
		@DisplayName("요청한 세션 하나만 무효화하고 브라우저의 세션 쿠키를 바로 만료시키는 Set-Cookie와 함께 성공으로 응답한다")
		void invalidatesRequestedSession() throws Exception {
			mockMvc.perform(post(LOGOUT).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andExpect(cookie().value("SESSION_ID", ""))
				.andExpect(cookie().maxAge("SESSION_ID", 0))
				.andExpect(cookie().path("SESSION_ID", "/"))
				.andExpect(cookie().httpOnly("SESSION_ID", true))
				.andExpect(cookie().secure("SESSION_ID", true))
				.andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("; SameSite=Lax")))
				.andDo(documentHandler(sessionCookie(),
					responseCookies(cookieWithName("SESSION_ID")
						.description("빈 값과 Max-Age=0. 브라우저에 남은 세션 쿠키를 바로 지움")),
					emptySuccessResponse()));

			then(authService).should().logout("documentation-session");
		}

		@Test
		@DisplayName("본문과 등록되지 않은 쿼리를 실어도 무시하고 요청한 세션 하나만 무효화한다")
		void ignoresBodyAndUnknownQuery() throws Exception {
			mockMvc.perform(post(LOGOUT).queryParam("all", "true").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"all\":true}"))
				.andExpect(status().isOk())
				.andExpect(cookie().maxAge("SESSION_ID", 0));

			then(authService).should().logout("documentation-session");
			then(authService).shouldHaveNoMoreInteractions();
		}

		@Test
		@DisplayName("세션 삭제가 실패하면 500(C003)이고 쿠키를 지우는 Set-Cookie를 보내지 않는다")
		void keepsCookieWhenSessionDeletionFails() throws Exception {
			willThrow(new IllegalStateException("session store down")).given(authService)
				.logout("documentation-session");

			mockMvc.perform(post(LOGOUT).cookie(SESSION))
				.andExpect(status().isInternalServerError())
				.andExpect(jsonPath("$.error.code").value(is(ErrorType.INTERNAL_SERVER_ERROR.getCode().name())))
				.andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
		}
	}

	@Nested
	@DisplayName("로그인 회원 조회")
	class GetMyInfoTest {

		@Test
		@DisplayName("세션 회원의 ID, 이메일, 닉네임만 응답한다")
		void returnsSessionMember() throws Exception {
			given(memberService.getMemberInfo(MEMBER_ID))
				.willReturn(new MemberProfile(MEMBER_ID, "docs@example.invalid", "여행자"));

			mockMvc.perform(get(ME).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is((int)MEMBER_ID)))
				.andExpect(jsonPath("$.data.email").value(is("docs@example.invalid")))
				.andExpect(jsonPath("$.data.nickname").value(is("여행자")))
				.andExpect(jsonPath("$.data.thumbnail_image_url").doesNotExist())
				.andDo(documentHandler(sessionCookie(),
					successResponse(
						fieldWithPath("id").description("로그인한 회원 ID"),
						fieldWithPath("email").optional().type(JsonFieldType.STRING)
							.description("회원 이메일. 과거 데이터는 null"),
						fieldWithPath("nickname").optional().type(JsonFieldType.STRING)
							.description("회원 닉네임. 과거 데이터는 null"))));
		}

		@Test
		@DisplayName("본문과 등록되지 않은 쿼리를 실어도 무시하고 세션 회원을 응답한다")
		void ignoresBodyAndUnknownQuery() throws Exception {
			given(memberService.getMemberInfo(MEMBER_ID))
				.willReturn(new MemberProfile(MEMBER_ID, "docs@example.invalid", "여행자"));

			mockMvc.perform(get(ME).queryParam("member_id", "8").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"member_id\":8}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.id").value(is((int)MEMBER_ID)));

			then(memberService).should().getMemberInfo(MEMBER_ID);
		}

		@Test
		@DisplayName("과거 데이터의 빈 이메일과 닉네임은 null로 응답한다")
		void writesNullLegacyFields() throws Exception {
			given(memberService.getMemberInfo(MEMBER_ID)).willReturn(new MemberProfile(MEMBER_ID, null, null));

			mockMvc.perform(get(ME).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is((int)MEMBER_ID)))
				.andExpect(jsonPath("$.data.email").value(nullValue()))
				.andExpect(jsonPath("$.data.nickname").value(nullValue()));
		}

		@Test
		@DisplayName("세션은 유효하지만 세션 회원이 없거나 활성 상태가 아니면 401(M004)로 응답한다")
		void rejectsInactiveMember() throws Exception {
			willThrow(new CoreException(ErrorType.UNAUTHORIZED_ACCESS)).given(memberService).getMemberInfo(MEMBER_ID);

			documentError(mockMvc.perform(get(ME).cookie(SESSION)), ErrorType.UNAUTHORIZED_ACCESS,
				"세션은 유효하지만 세션 회원이 없거나 활성 상태가 아님");
		}
	}
}
