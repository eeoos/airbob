package kr.kro.airbob.core.api.controller.v1.member;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.test.web.servlet.ResultActions;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.member.NewMember;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@DisplayName("회원 API")
class MemberControllerTest extends ControllerDocsTest {

	private static final String MEMBERS = "/api/v1/members";

	@Autowired
	private MemberService memberService;

	@Autowired
	private ObjectMapper objectMapper;

	@Nested
	@DisplayName("회원 가입")
	class SignupTest {

		static Stream<Map<String, Object>> invalidSignups() {
			String longEmail = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(63);
			return Stream.of(Map.of(),
				withField("nickname", "a".repeat(21)), withField("nickname", "   "),
				withField("password", "short"), withField("password", "a".repeat(21)),
				withField("email", ""), withField("email", "invalid-email"), withField("email", longEmail),
				withField("thumbnail_image_url", "a".repeat(256)));
		}

		private static Map<String, Object> withField(String name, Object value) {
			Map<String, Object> signup = new HashMap<>(Map.of("nickname", "여행자", "email",
				"docs@example.invalid", "password", "example-password"));
			signup.put(name, value);
			return signup;
		}

		@Test
		@DisplayName("활성 일반 회원을 만들고 201과 data를 null로 응답하며 세션은 발급하지 않는다")
		void createsMemberWithoutSession() throws Exception {
			mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON).content("""
				{"nickname":"여행자","email":"docs@example.invalid","password":"example-password",\
				"thumbnail_image_url":"https://example.invalid/profile.jpg"}"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andExpect(header().doesNotExist("Set-Cookie"))
				.andDo(documentHandler(
					requestFields(
						fieldWithPath("nickname").description("회원 표시 이름. 1~20자, 공백만은 불가"),
						fieldWithPath("email").description("가입할 이메일. 이메일 형식, 최대 255자, 기존 회원(탈퇴·휴면 포함)과 중복 불가"),
						fieldWithPath("password").description("비밀번호. 8~20자, 공백만은 불가"),
						fieldWithPath("thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description(
								"회원 썸네일 URL. 호스트가 있는 https URL만(포트는 1~65535, 공백·제어 문자 불가, 국제화 도메인은 Punycode(xn--) 표기), 최대 255자, 생략하거나 null 가능(빈 문자열은 불가)")),
					emptySuccessResponse()));

			then(memberService).should().createMember(new NewMember("docs@example.invalid", "example-password", "여행자",
				"https://example.invalid/profile.jpg"));
		}

		@Test
		@DisplayName("썸네일을 생략하면 null로 넘긴다")
		void acceptsOmittedThumbnail() throws Exception {
			mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content("{\"nickname\":\"여행자\",\"email\":\"docs@example.invalid\",\"password\":\"example-password\"}"))
				.andExpect(status().isCreated());

			then(memberService).should()
				.createMember(new NewMember("docs@example.invalid", "example-password", "여행자", null));
		}

		@ParameterizedTest
		@ValueSource(strings = {"http://example.invalid/profile.jpg", "javascript:alert(1)",
			"ftp://example.invalid/profile.jpg", "data:image/png;base64,AAAA", "//example.invalid/profile.jpg",
			"example.invalid/profile.jpg", "https://", "https:///profile.jpg", "https://exa mple.invalid/a.jpg",
			" https://example.invalid/profile.jpg", "", "   ", "https://:443/a.png", "https://@/a.png",
			"https://example.invalid:abc", "https://example.invalid/a\u3000b.png", "https:example.invalid",
			"https://example.invalid:0", "https://example.invalid:65536", "https://example.invalid/a\u0007.png"})
		@DisplayName("썸네일 URL이 호스트가 있는 https URL이 아니면(빈 문자열, 호스트 없음, 잘못된 포트, 유니코드 공백·제어 문자 포함) 서비스 호출 없이 400(C001)과 thumbnail_image_url 항목으로 거절한다")
		void rejectsNonHttpsThumbnail(String url) throws Exception {
			documentError(mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(withField("thumbnail_image_url", url))))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("thumbnail_image_url")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("https URL이어야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "썸네일 URL이 https URL이 아님(빈 문자열 포함)");

			then(memberService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@NullSource
		@ValueSource(strings = {"https://example.invalid/profile.jpg", "https://cdn.example.invalid",
			"https://example.invalid:8443/a.png?size=1#top", "HTTPS://example.invalid/profile.jpg",
			"https://user@example.invalid/a.png", "https://example.invalid:1/a.png",
			"https://example.invalid:65535/a.png"})
		@DisplayName("썸네일 URL은 null이거나 호스트가 있는 https URL이면 받는다(스킴은 대소문자 무관, 사용자 정보와 호스트 범위는 아직 보지 않음)")
		void acceptsHttpsThumbnail(String url) throws Exception {
			mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(withField("thumbnail_image_url", url))))
				.andExpect(status().isCreated());

			then(memberService).should()
				.createMember(new NewMember("docs@example.invalid", "example-password", "여행자", url));
		}

		@ParameterizedTest
		@MethodSource("invalidSignups")
		@DisplayName("필수 값이 없거나 길이·형식이 맞지 않으면 400(C001)으로 거절하고 거절 값 없이 JSON 이름과 한국어 사유를 돌려준다")
		void rejectsInvalidSignup(Map<String, Object> signup) throws Exception {
			ResultActions actions = mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(signup)));

			documentError(actions, ErrorType.INVALID_INPUT_VALUE,
				"필수 값 누락, 닉네임 1~20자·비밀번호 8~20자·이메일 형식과 255자·썸네일 255자 위반");
			JsonNode errors = objectMapper.readTree(actions.andReturn().getResponse().getContentAsString())
				.at("/error/data");
			assertThat(errors).isNotEmpty();
			for (JsonNode error : errors) {
				assertThat(error.has("value")).isFalse();
				assertThat(error.path("field").asString()).isIn("nickname", "email", "password", "thumbnail_image_url");
				assertThat(error.path("reason").asString()).containsPattern("\\p{IsHangul}");
			}
			then(memberService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이미 등록된 이메일이면 409(M002)로 응답한다")
		void rejectsDuplicateEmail() throws Exception {
			willThrow(new CoreException(ErrorType.EMAIL_DUPLICATION)).given(memberService).createMember(any());

			documentError(mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(
					"{\"nickname\":\"여행자\",\"email\":\"docs@example.invalid\",\"password\":\"example-password\"}")),
				ErrorType.EMAIL_DUPLICATION, "탈퇴·휴면을 포함한 기존 회원의 이메일(동시 가입 포함)");
		}
	}
}
