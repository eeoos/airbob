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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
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

		// 테스트 설정의 이미지 저장소 주소(cloud.cloudfront.domain) 아래 주소
		private static final String STORED_IMAGE = "https://images.airbob.test/profile/traveler.jpg";
		private static final String INVALID_SIGNUP = "필수 값 누락, 닉네임 1~20자·비밀번호 8~20자(공백만 불가)·이메일 형식과 255자·썸네일 255자 위반";
		// 형식이 맞는 255 UTF-16 단위 이메일(로컬 부분 64자, 도메인 이름표 63자 이하)
		private static final String EMAIL_255 = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "."
			+ "d".repeat(62);

		static Stream<Map<String, Object>> invalidSignups() {
			String longEmail = "a".repeat(64) + "@" + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(63);
			return Stream.of(Map.of(),
				withField("nickname", "a".repeat(21)), withField("nickname", "   "),
				withField("password", "short"), withField("password", "a".repeat(21)),
				withField("email", ""), withField("email", "invalid-email"), withField("email", longEmail),
				withField("thumbnail_image_url", "a".repeat(256)));
		}

		static Stream<Arguments> boundarySignups() {
			return Stream.of(
				Arguments.of("닉네임 1자", withField("nickname", "a")),
				Arguments.of("닉네임 20자", withField("nickname", "a".repeat(20))),
				Arguments.of("닉네임 이모지 10개(20단위)", withField("nickname", "😀".repeat(10))),
				Arguments.of("비밀번호 8자", withField("password", "a".repeat(8))),
				Arguments.of("비밀번호 20자", withField("password", "a".repeat(20))),
				Arguments.of("이메일 255단위", withField("email", EMAIL_255)),
				Arguments.of("썸네일 255단위", withField("thumbnail_image_url",
					"https://images.airbob.test/" + "a".repeat(255 - "https://images.airbob.test/".length()))),
				Arguments.of("앞뒤 공백 닉네임·비밀번호", withFields(Map.of("nickname", " 여행자 ", "password", " password1 "))));
		}

		static Stream<Arguments> singleFieldViolations() {
			return Stream.of(
				Arguments.of("nickname", withField("nickname", "a".repeat(21))),
				Arguments.of("nickname", withField("nickname", "😀".repeat(10) + "a")),
				Arguments.of("nickname", withField("nickname", "\u3000\u3000")),
				Arguments.of("nickname", withField("nickname", "\u00A0\u00A0")),
				Arguments.of("nickname", withField("nickname", "\u2007\u2007")),
				Arguments.of("nickname", withField("nickname", "\u202F\u202F")),
				Arguments.of("password", withField("password", "a".repeat(7))),
				Arguments.of("password", withField("password", "a".repeat(21))),
				Arguments.of("password", withField("password", " ".repeat(8))),
				Arguments.of("password", withField("password", "\u00A0".repeat(8))),
				Arguments.of("password", withField("password", "\u2007".repeat(8))),
				Arguments.of("password", withField("password", "\u202F".repeat(8))),
				Arguments.of("email", withField("email", EMAIL_255 + "d")),
				Arguments.of("email", withField("email", " docs@example.invalid")),
				Arguments.of("email", withField("email", "docs@example.invalid ")),
				Arguments.of("email", withField("email", "\u00A0docs@example.invalid")),
				Arguments.of("email", withField("email", "\u202Fdocs@example.invalid")),
				Arguments.of("email", withField("email", "docs@example.invalid\u00A0")),
				Arguments.of("thumbnail_image_url", withField("thumbnail_image_url",
					"https://images.airbob.test/" + "a".repeat(256 - "https://images.airbob.test/".length()))));
		}

		private static Map<String, Object> withField(String name, Object value) {
			Map<String, Object> signup = new HashMap<>();
			signup.put(name, value);
			return withFields(signup);
		}

		private static Map<String, Object> withFields(Map<String, Object> fields) {
			Map<String, Object> signup = new HashMap<>(Map.of("nickname", "여행자", "email",
				"docs@example.invalid", "password", "example-password"));
			signup.putAll(fields);
			return signup;
		}

		@Test
		@DisplayName("활성 일반 회원을 만들고 201과 data를 null로 응답하며 세션은 발급하지 않는다")
		void createsMemberWithoutSession() throws Exception {
			mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON).content("""
				{"nickname":"여행자","email":"docs@example.invalid","password":"example-password",\
				"thumbnail_image_url":"%s"}""".formatted(STORED_IMAGE)))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andExpect(header().doesNotExist("Set-Cookie"))
				.andDo(documentHandler(
					requestFields(
						fieldWithPath("nickname").description("회원 표시 이름. 1~20자, 공백만은 불가. 앞뒤 공백도 받은 그대로 저장"),
						fieldWithPath("email").description(
							"가입할 이메일. 이메일 형식, 최대 255자, 앞뒤 공백(U+00A0 같은 유니코드 공백 포함) 불가. 기존 회원(탈퇴·휴면 포함)과 대소문자, 전각·반각, ①·² 같은 원문자·위첨자처럼 글자 모양만 달라도 중복"),
						fieldWithPath("password").description("비밀번호. 8~20자, 공백만은 불가. 앞뒤 공백도 비밀번호의 일부"),
						fieldWithPath("thumbnail_image_url").optional().type(JsonFieldType.STRING)
							.description(
								"회원 썸네일 URL. 이 서비스의 이미지 저장소가 준 https 주소만, 최대 255자. 없으면 생략하거나 null(빈 문자열은 불가)")),
					emptySuccessResponse()));

			then(memberService).should().createMember(new NewMember("docs@example.invalid", "example-password", "여행자",
				STORED_IMAGE));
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
		@ValueSource(strings = {"https://tracker.example/p.png", "http://images.airbob.test/p.png",
			"ftp://images.airbob.test/p.png", "javascript:alert(1)", "data:image/png;base64,AAAA", "/a.png",
			"//images.airbob.test/a.png", "images.airbob.test/a.png", "https://images.airbob.test/a b.png",
			" https://images.airbob.test/a.png", "", "   ", "https:///a.png", "https://images.airbob.test",
			"https://images.airbob.test:8443/a.png", "https://images.airbob.test@tracker.example/a.png",
			"https://images.airbob.test.tracker.example/a.png", "https://\u0131mages.airbob.test/a.png",
			"https://\u0130MAGES.airbob.test/a.png", "https://images.airbob.te\u017Ft/a.png"})
		@DisplayName("썸네일 URL이 이미지 저장소의 https 주소가 아니면(다른 호스트·스킴, 대소문자를 바꾸면 ASCII 호스트와 같아지는 ı·İ·ſ 호스트, 상대 주소, 호스트 없는 주소, 빈 문자열, 공백이 든 값) 서비스 호출 없이 400(C001)과 thumbnail_image_url 항목으로 거절한다")
		void rejectsThumbnailOutsideImageStorage(String url) throws Exception {
			documentError(mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(withField("thumbnail_image_url", url))))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("thumbnail_image_url")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("이미지 저장소의 https 주소여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "썸네일 URL이 이미지 저장소의 https 주소가 아님");

			then(memberService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@NullSource
		@ValueSource(strings = {STORED_IMAGE, "HTTPS://images.airbob.test/profile/traveler.jpg",
			"https://IMAGES.airbob.test/profile/traveler.jpg", "https://images.airbob.test/a.png?size=1#top"})
		@DisplayName("썸네일 URL은 null이거나 이미지 저장소의 https 주소면 받는다(스킴·호스트는 대소문자 무관)")
		void acceptsImageStorageThumbnail(String url) throws Exception {
			mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(withField("thumbnail_image_url", url))))
				.andExpect(status().isCreated());

			then(memberService).should()
				.createMember(new NewMember("docs@example.invalid", "example-password", "여행자", url));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("boundarySignups")
		@DisplayName("길이 한도 값과 앞뒤 공백이 있는 닉네임·비밀번호는 받아 받은 값 그대로 서비스에 넘긴다")
		void acceptsBoundaryValuesAsSent(String name, Map<String, Object> signup) throws Exception {
			mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(signup)))
				.andExpect(status().isCreated());

			then(memberService).should().createMember(new NewMember((String)signup.get("email"),
				(String)signup.get("password"), (String)signup.get("nickname"),
				(String)signup.get("thumbnail_image_url")));
		}

		@ParameterizedTest(name = "{0} {1}")
		@MethodSource("singleFieldViolations")
		@DisplayName("한 필드만 길이·공백·형식을 어기면 400(C001)이고 오류 항목은 그 필드뿐이며 서비스를 부르지 않는다")
		void rejectsOnlyTheViolatingField(String field, Map<String, Object> signup) throws Exception {
			ResultActions actions = mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(signup)));

			documentError(actions, ErrorType.INVALID_INPUT_VALUE, INVALID_SIGNUP);
			assertThat(errorFields(actions)).containsOnly(field);
			then(memberService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"{}",
			"{\"nickname\":null,\"email\":null,\"password\":null,\"thumbnail_image_url\":null}"})
		@DisplayName("필수 필드가 없거나 null이면 400(C001)이고 오류 항목은 nickname·email·password 셋이다")
		void rejectsMissingRequiredFields(String body) throws Exception {
			ResultActions actions = mockMvc
				.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON).content(body));

			documentError(actions, ErrorType.INVALID_INPUT_VALUE, INVALID_SIGNUP);
			assertThat(errorFields(actions)).containsExactlyInAnyOrder("nickname", "email", "password");
			then(memberService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("유효한 가입 본문에 회원 ID 필드를 실으면 400(C001)이고 오류 항목은 member_id다")
		void rejectsMemberIdInBody() throws Exception {
			ResultActions actions = mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(withField("member_id", 8))));

			actions.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C001")));
			assertThat(errorFields(actions)).containsExactly("member_id");
			then(memberService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@MethodSource("invalidSignups")
		@DisplayName("필수 값이 없거나 길이·형식이 맞지 않으면 400(C001)으로 거절하고 거절 값 없이 JSON 이름과 한국어 사유를 돌려준다")
		void rejectsInvalidSignup(Map<String, Object> signup) throws Exception {
			ResultActions actions = mockMvc.perform(post(MEMBERS).contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(signup)));

			documentError(actions, ErrorType.INVALID_INPUT_VALUE, INVALID_SIGNUP);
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
				ErrorType.EMAIL_DUPLICATION, "탈퇴·휴면을 포함한 기존 회원의 이메일(대소문자·전각·원문자처럼 글자 모양만 다른 주소, 동시 가입 포함)");
		}

		private List<String> errorFields(ResultActions actions) throws Exception {
			List<String> fields = new ArrayList<>();
			objectMapper.readTree(actions.andReturn().getResponse().getContentAsString()).at("/error/data")
				.forEach(error -> fields.add(error.path("field").asString()));
			return fields.stream().distinct().toList();
		}
	}
}
