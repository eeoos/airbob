package kr.kro.airbob.core.api.controller.v1.commoncode;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.FieldDescriptor;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.commoncode.CommonCodeAdminService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeDetail;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroupDetail;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroupPatch;
import kr.kro.airbob.core.domain.commoncode.CommonCodePatch;
import kr.kro.airbob.core.domain.commoncode.NewCommonCode;
import kr.kro.airbob.core.domain.commoncode.NewCommonCodeGroup;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("공통 코드 관리 API")
class CommonCodeAdminControllerTest extends ControllerDocsTest {

	private static final String GROUPS = "/api/v1/admin/common-code-groups";
	private static final String GROUP = GROUPS + "/{groupCode}";
	private static final String CODES = "/api/v1/admin/common-codes/{group}";
	private static final String CODE = CODES + "/{code}";
	private static final String IDEOGRAPHIC_SPACE = "　";

	@Autowired
	private CommonCodeAdminService commonCodeAdminService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	private static FieldDescriptor[] groupFields() {
		return new FieldDescriptor[] {
			fieldWithPath("group_code").description("그룹 코드. 공통 코드 조회·생성·관리 경로의 그룹 식별자"),
			fieldWithPath("group_name").description("그룹 표시명"),
			fieldWithPath("description").optional().type(JsonFieldType.STRING).description("그룹 설명. 없으면 null 또는 빈 문자열"),
			fieldWithPath("active").description("그룹 활성 여부. false이면 공개 조회가 없는 그룹과 같은 404(CC001). 입력 이름은 is_active")};
	}

	private static FieldDescriptor[] codeFields() {
		return new FieldDescriptor[] {
			fieldWithPath("code").description("그룹 내 고유 코드. 수정 경로의 code에 사용"),
			fieldWithPath("name").description("코드 표시명"),
			fieldWithPath("description").optional().type(JsonFieldType.STRING).description("코드 설명. 없으면 null 또는 빈 문자열"),
			fieldWithPath("sort_order").description("정렬 값. 오름차순, 같으면 code의 글자 코드 순서(숫자 → 대문자 → 밑줄), 음수 가능"),
			fieldWithPath("active").description("코드 자체의 활성 여부. 그룹의 활성 여부와 별개. 입력 이름은 is_active")};
	}

	// 생성은 @NotBlank도 있어 일반 공백은 @NotBlank가 먼저 잡으므로 @NotBlank가 통과시키는 유니코드 공백으로 확인
	static Stream<Arguments> blankNames() {
		return Stream.of("\u00A0".repeat(101), "\u0085").flatMap(blank -> Stream.of(
			Arguments.of("그룹 생성", post(GROUPS)
				.content("{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"" + blank + "\"}"), "group_name"),
			Arguments.of("그룹 수정", patch(GROUP, "example_group").content("{\"group_name\":\"" + blank + "\"}"),
				"group_name"),
			Arguments.of("코드 생성", post(CODES, "amenity_type")
				.content("{\"code\":\"WIFI\",\"name\":\"" + blank + "\"}"), "name"),
			Arguments.of("코드 수정", patch(CODE, "amenity_type", "WIFI").content("{\"name\":\"" + blank + "\"}"),
				"name")));
	}

	@ParameterizedTest(name = "[{index}] {0}")
	@MethodSource("blankNames")
	@DisplayName("유니코드 공백(줄 바꿈 없는 공백 101자, NEL)만 있는 이름은 길이 위반보다 공백을 먼저 알려 공백 사유 한 항목으로 400(C001) 거절한다")
	void reportsBlankNameBeforeLength(String label, MockHttpServletRequestBuilder request, String field)
		throws Exception {
		mockMvc.perform(request.cookie(SESSION).contentType(MediaType.APPLICATION_JSON))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is("C001")))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)))
			.andExpect(jsonPath("$.error.data[0].reason").value(is("공백일 수 없습니다.")));

		then(commonCodeAdminService).shouldHaveNoInteractions();
	}

	@Nested
	@DisplayName("공통 코드 그룹 조회")
	class GetGroupsTest {

		@Test
		@DisplayName("활성·비활성 그룹을 모두 응답한다")
		void returnsActiveAndInactiveGroups() throws Exception {
			given(commonCodeAdminService.getGroups()).willReturn(List.of(
				new CommonCodeGroupDetail("ACCOMMODATION_TYPE", "숙소 유형", "숙소 등록의 유형 선택", true),
				new CommonCodeGroupDetail("AMENITY_TYPE", "편의시설", null, false)));

			mockMvc.perform(get(GROUPS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data[0].group_code").value(is("ACCOMMODATION_TYPE")))
				.andExpect(jsonPath("$.data[0].group_name").value(is("숙소 유형")))
				.andExpect(jsonPath("$.data[1].description").value(nullValue()))
				.andExpect(jsonPath("$.data[1].active").value(is(false)))
				.andExpect(jsonPath("$.data[1].is_active").doesNotExist())
				.andDo(documentHandler(sessionCookie(), successListResponse(groupFields())));
		}
	}

	@Nested
	@DisplayName("공통 코드 그룹 생성")
	class CreateGroupTest {

		static Stream<String> invalidGroups() {
			return Stream.of("{}", "{\"group_code\":\"BAD-CODE\",\"group_name\":\"이름\"}",
				"{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"" + IDEOGRAPHIC_SPACE + "\"}",
				"{\"group_code\":\"" + "A".repeat(51) + "\",\"group_name\":\"이름\"}",
				"{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"" + "이".repeat(101) + "\"}",
				"{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"이름\",\"description\":\"" + "설".repeat(256) + "\"}",
				"null");
		}

		@Test
		@DisplayName("그룹을 만들고 201과 만든 그룹을 Location 헤더 없이 응답한다")
		void createsGroup() throws Exception {
			given(commonCodeAdminService.createGroup(any()))
				.willReturn(new CommonCodeGroupDetail("EXAMPLE_GROUP", "예시 그룹", "선택 목록에 표시할 그룹", true));

			mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("""
				{"group_code":"EXAMPLE_GROUP","group_name":"예시 그룹","description":"선택 목록에 표시할 그룹","is_active":true}"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.group_code").value(is("EXAMPLE_GROUP")))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					requestFields(
						fieldWithPath("group_code").description(
							"그룹 코드. 영문자로 시작하는 영문·숫자·밑줄 1~50자(앞뒤 공백 불가), 대문자로 저장, 생성 후 변경 불가, 동시 요청에도 중복 불가"),
						fieldWithPath("group_name").description("그룹 표시명. 최대 100자, 빈 값·공백만은 불가(유니코드 공백 포함)"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("그룹 설명. 최대 255자, 생략·null이면 설명 없음, 빈 문자열 허용"),
						fieldWithPath("is_active").optional().type(JsonFieldType.BOOLEAN)
							.description("그룹 활성 여부. 생략·null이면 true")),
					successResponse(groupFields())));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"{\"group_code\":\"example_group\",\"group_name\":\"예시 그룹\"}",
			"{\"group_code\":\"example_group\",\"group_name\":\"예시 그룹\",\"is_active\":null}"})
		@DisplayName("소문자 그룹 코드를 받은 그대로 넘기고 생략·null인 선택 값은 null로 넘기며 응답은 대문자로 저장한 코드와 활성 상태다")
		void passesGroupCodeAndOmittedValuesAsNull(String body) throws Exception {
			given(commonCodeAdminService.createGroup(any()))
				.willReturn(new CommonCodeGroupDetail("EXAMPLE_GROUP", "예시 그룹", null, true));

			mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.group_code").value(is("EXAMPLE_GROUP")))
				.andExpect(jsonPath("$.data.active").value(is(true)));

			then(commonCodeAdminService).should()
				.createGroup(new NewCommonCodeGroup("example_group", "예시 그룹", null, null));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {" EXAMPLE_GROUP", "EXAMPLE_GROUP ", IDEOGRAPHIC_SPACE + "EXAMPLE_GROUP"})
		@DisplayName("그룹 코드의 앞뒤 공백(유니코드 공백 포함)은 지우지 않고 400(C001)과 group_code 항목으로 거절한다")
		void rejectsGroupCodeWithSurroundingSpaces(String groupCode) throws Exception {
			mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"group_code\":\"" + groupCode + "\",\"group_name\":\"예시 그룹\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C001")))
				.andExpect(jsonPath("$.error.data[0].field").value(is("group_code")));

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("is_active를 false로 보내면 비활성 그룹으로 넘긴다")
		void passesExplicitInactiveGroup() throws Exception {
			given(commonCodeAdminService.createGroup(any()))
				.willReturn(new CommonCodeGroupDetail("EXAMPLE_GROUP", "예시 그룹", null, false));

			mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"예시 그룹\",\"is_active\":false}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.active").value(is(false)));

			then(commonCodeAdminService).should()
				.createGroup(new NewCommonCodeGroup("EXAMPLE_GROUP", "예시 그룹", null, false));
		}

		@ParameterizedTest
		@MethodSource("invalidGroups")
		@DisplayName("필수 값이 없거나 형식·길이가 맞지 않거나 본문이 null이면 400(C001)으로 거절한다")
		void rejectsInvalidGroup(String body) throws Exception {
			documentError(mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorType.INVALID_INPUT_VALUE,
				"필수 값 누락, 그룹 코드 형식·50자, 이름 100자·공백만, 설명 255자 위반, 본문 null");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"\"invalid\"", "\"\""})
		@DisplayName("is_active가 true·false로 읽히지 않으면 400(C004)과 is_active 항목으로 거절한다")
		void rejectsNonBooleanActive(String active) throws Exception {
			documentError(mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"이름\",\"is_active\":" + active + "}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("is_active"))), ErrorType.INVALID_TYPE_VALUE,
				"is_active가 true·false로 읽히지 않음(빈 문자열 포함), error.data에 is_active");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("이미 있는 그룹 코드면 409(CC004)로 응답한다")
		void rejectsDuplicateGroup() throws Exception {
			willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_DUPLICATE)).given(commonCodeAdminService)
				.createGroup(any());

			documentError(mockMvc.perform(post(GROUPS).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"group_code\":\"EXAMPLE_GROUP\",\"group_name\":\"예시 그룹\"}")),
				ErrorType.COMMON_CODE_GROUP_DUPLICATE, "같은 그룹 코드가 있음(동시 요청 포함)");
		}
	}

	@Nested
	@DisplayName("공통 코드 그룹 수정")
	class UpdateGroupTest {

		static Stream<String> invalidPatches() {
			return Stream.of("{\"group_name\":\"\"}", "{\"group_name\":\"" + IDEOGRAPHIC_SPACE + "\"}",
				"{\"group_name\":\"" + "이".repeat(101) + "\"}", "{\"description\":\"" + "설".repeat(256) + "\"}",
				"null");
		}

		@Test
		@DisplayName("경로의 그룹 코드를 대문자로 바꾸고 보낸 값만 바꿔 수정한 그룹을 응답한다")
		void updatesOnlyGivenValues() throws Exception {
			given(commonCodeAdminService.updateGroup(eq("EXAMPLE_GROUP"), any()))
				.willReturn(new CommonCodeGroupDetail("EXAMPLE_GROUP", "예시 그룹", "", false));

			mockMvc.perform(patch(GROUP, "example_group").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"group_name\":null,\"description\":\"\",\"is_active\":false}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.active").value(is(false)))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("groupCode")
						.description("수정할 그룹 코드. 대문자로 바꾼 뒤 글자가 정확히 같은 것만 찾음(앞뒤 공백·악센트·전각이 다르면 없는 값)")),
					requestFields(
						fieldWithPath("group_name").optional().type(JsonFieldType.STRING)
							.description("바꿀 그룹 표시명. 생략·null이면 유지, 최대 100자, 빈 값·공백만은 불가"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("바꿀 설명. 생략·null이면 유지, 빈 문자열이면 비움, 최대 255자"),
						fieldWithPath("is_active").optional().type(JsonFieldType.BOOLEAN)
							.description("바꿀 활성 여부. 생략·null이면 유지. false이면 공개 조회가 404(CC001)이고 하위 코드의 active는 그대로")),
					successResponse(groupFields())));

			then(commonCodeAdminService).should()
				.updateGroup("EXAMPLE_GROUP", new CommonCodeGroupPatch(null, "", false));
		}

		@Test
		@DisplayName("빈 객체도 받아 아무것도 바꾸지 않는 수정으로 넘긴다")
		void acceptsEmptyPatch() throws Exception {
			given(commonCodeAdminService.updateGroup(eq("EXAMPLE_GROUP"), any()))
				.willReturn(new CommonCodeGroupDetail("EXAMPLE_GROUP", "예시 그룹", null, true));

			mockMvc.perform(patch(GROUP, "example_group").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isOk());

			then(commonCodeAdminService).should()
				.updateGroup("EXAMPLE_GROUP", new CommonCodeGroupPatch(null, null, null));
		}

		@Test
		@DisplayName("새 이름·명시한 description:null·is_active:false는 설명을 유지하고 이름과 활성 여부만 바꾸는 수정으로 넘긴다")
		void renamesAndDeactivatesGroupKeepingNullDescription() throws Exception {
			given(commonCodeAdminService.updateGroup(eq("EXAMPLE_GROUP"), any()))
				.willReturn(new CommonCodeGroupDetail("EXAMPLE_GROUP", "새 이름", "기존 설명", false));

			mockMvc.perform(patch(GROUP, "example_group").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"group_name\":\"새 이름\",\"description\":null,\"is_active\":false}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.group_code").value(is("EXAMPLE_GROUP")))
				.andExpect(jsonPath("$.data.group_name").value(is("새 이름")))
				.andExpect(jsonPath("$.data.active").value(is(false)));

			then(commonCodeAdminService).should()
				.updateGroup("EXAMPLE_GROUP", new CommonCodeGroupPatch("새 이름", null, false));
		}

		@ParameterizedTest
		@MethodSource("invalidPatches")
		@DisplayName("이름이 비었거나 공백뿐이거나 길이를 넘거나 본문이 null이면 400(C001)으로 거절한다")
		void rejectsInvalidPatch(String body) throws Exception {
			documentError(mockMvc.perform(patch(GROUP, "example_group").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"이름 빈 값·공백만·100자, 설명 255자 위반, 본문 null");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"\"invalid\"", "\"\""})
		@DisplayName("is_active가 true·false로 읽히지 않으면 400(C004)과 is_active 항목으로 거절한다")
		void rejectsNonBooleanActive(String active) throws Exception {
			documentError(mockMvc.perform(patch(GROUP, "example_group").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{\"is_active\":" + active + "}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("is_active"))), ErrorType.INVALID_TYPE_VALUE,
				"is_active가 true·false로 읽히지 않음(빈 문자열 포함), error.data에 is_active");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없는 그룹이면 404(CC001)로 응답한다")
		void rejectsMissingGroup() throws Exception {
			willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND)).given(commonCodeAdminService)
				.updateGroup(eq("EXAMPLE_GROUP"), any());

			documentError(mockMvc.perform(patch(GROUP, "example_group").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{}")), ErrorType.COMMON_CODE_GROUP_NOT_FOUND,
				"그룹이 없음");
		}
	}

	@Nested
	@DisplayName("공통 코드 전체 조회")
	class GetAllTest {

		@Test
		@DisplayName("그룹의 활성 여부와 관계없이 활성·비활성 코드를 모두 응답한다")
		void returnsActiveAndInactiveCodes() throws Exception {
			given(commonCodeAdminService.getAll("AMENITY_TYPE")).willReturn(List.of(
				new CommonCodeDetail("WIFI", "무선 인터넷", "숙소 전체 무선 인터넷", 1, true),
				new CommonCodeDetail("PARKING", "주차", null, 2, false)));

			mockMvc.perform(get(CODES, "amenity_type").cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data[1].description").value(nullValue()))
				.andExpect(jsonPath("$.data[1].active").value(is(false)))
				.andExpect(jsonPath("$.data[1].is_active").doesNotExist())
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("group")
						.description("조회할 그룹 코드. 대문자로 바꾼 뒤 글자가 정확히 같은 것만 찾음(앞뒤 공백·악센트·전각이 다르면 없는 값), 비활성 그룹도 가능")),
					successListResponse(codeFields())));
		}

		@Test
		@DisplayName("코드가 없는 그룹이면 빈 배열로 응답한다")
		void returnsEmptyList() throws Exception {
			given(commonCodeAdminService.getAll("EMPTY_GROUP")).willReturn(List.of());

			mockMvc.perform(get(CODES, "empty_group").cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").isArray())
				.andExpect(jsonPath("$.data").isEmpty());
		}

		@Test
		@DisplayName("없는 그룹이면 404(CC001)로 응답한다")
		void rejectsMissingGroup() throws Exception {
			willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND)).given(commonCodeAdminService)
				.getAll("MISSING_GROUP");

			documentError(mockMvc.perform(get(CODES, "missing_group").cookie(SESSION)),
				ErrorType.COMMON_CODE_GROUP_NOT_FOUND, "그룹이 없음");
		}
	}

	@Nested
	@DisplayName("공통 코드 생성")
	class CreateTest {

		static Stream<String> invalidCodes() {
			return Stream.of("{}", "{\"code\":\"BAD-CODE\",\"name\":\"이름\"}",
				"{\"code\":\"WIFI\",\"name\":\"" + IDEOGRAPHIC_SPACE + "\"}",
				"{\"code\":\"" + "A".repeat(51) + "\",\"name\":\"이름\"}",
				"{\"code\":\"WIFI\",\"name\":\"" + "이".repeat(101) + "\"}",
				"{\"code\":\"WIFI\",\"name\":\"이름\",\"description\":\"" + "설".repeat(256) + "\"}", "null");
		}

		static Stream<Arguments> unreadableCodes() {
			return Stream.of(
				Arguments.of("{\"code\":\"WIFI\",\"name\":\"이름\",\"is_active\":\"invalid\"}", "is_active"),
				Arguments.of("{\"code\":\"WIFI\",\"name\":\"이름\",\"sort_order\":2147483648}", "sort_order"),
				Arguments.of("{\"code\":\"WIFI\",\"name\":\"이름\",\"sort_order\":-2147483649}", "sort_order"),
				Arguments.of("{\"code\":\"WIFI\",\"name\":\"이름\",\"sort_order\":1.5}", "sort_order"),
				Arguments.of("{\"code\":[\"WIFI\"],\"name\":\"이름\"}", "code"));
		}

		@Test
		@DisplayName("그룹을 대문자로 바꿔 코드를 만들고 201과 만든 코드를 Location 헤더 없이 응답한다")
		void createsCode() throws Exception {
			given(commonCodeAdminService.create(eq("AMENITY_TYPE"), any()))
				.willReturn(new CommonCodeDetail("WIFI", "무선 인터넷", "숙소 전체 무선 인터넷", 1, true));

			mockMvc
				.perform(post(CODES, "amenity_type").cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("""
					{"code":"WIFI","name":"무선 인터넷","description":"숙소 전체 무선 인터넷","sort_order":1,"is_active":true}"""))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.code").value(is("WIFI")))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("group").description(
						"코드를 만들 기존 그룹 코드. 대문자로 바꾼 뒤 글자가 정확히 같은 것만 찾음(앞뒤 공백·악센트·전각이 다르면 없는 값), 비활성 그룹도 가능")),
					requestFields(
						fieldWithPath("code").description(
							"그룹 내 고유 코드. 영문자로 시작하는 영문·숫자·밑줄 1~50자(앞뒤 공백 불가), 대문자로 저장, 생성 후 변경 불가, 동시 요청에도 중복 불가"),
						fieldWithPath("name").description("코드 표시명. 최대 100자, 빈 값·공백만은 불가(유니코드 공백 포함)"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("설명. 최대 255자, 생략·null이면 설명 없음, 빈 문자열 허용"),
						fieldWithPath("sort_order").optional().type(JsonFieldType.NUMBER)
							.description("32비트 정렬 값. 생략·null이면 0, 음수 가능"),
						fieldWithPath("is_active").optional().type(JsonFieldType.BOOLEAN)
							.description("코드 활성 여부. 생략·null이면 true. 공개 목록에는 그룹과 코드가 모두 활성인 것만 표시")),
					successResponse(codeFields())));
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {" wifi", "wifi ", IDEOGRAPHIC_SPACE + "wifi" + IDEOGRAPHIC_SPACE})
		@DisplayName("코드의 앞뒤 공백(유니코드 공백 포함)은 지우지 않고 400(C001)과 code 항목으로 거절한다")
		void rejectsCodeWithSurroundingSpaces(String code) throws Exception {
			mockMvc.perform(post(CODES, "amenity_type").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"" + code + "\",\"name\":\"무선 인터넷\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C001")))
				.andExpect(jsonPath("$.error.data[0].field").value(is("code")));

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("소문자 코드와 음수 정렬 값·비활성을 받은 그대로 넘기고 응답은 대문자로 저장한 코드다")
		void passesLowercaseCode() throws Exception {
			given(commonCodeAdminService.create(eq("AMENITY_TYPE"), any()))
				.willReturn(new CommonCodeDetail("WIFI", "무선 인터넷", null, -1, false));

			mockMvc.perform(post(CODES, "amenity_type").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"wifi\",\"name\":\"무선 인터넷\",\"sort_order\":-1,\"is_active\":false}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.data.code").value(is("WIFI")));

			then(commonCodeAdminService).should()
				.create("AMENITY_TYPE", new NewCommonCode("wifi", "무선 인터넷", null, -1, false));
		}

		@Test
		@DisplayName("생략한 설명·정렬 값·활성 여부는 null로 넘긴다")
		void passesOmittedOptionalValuesAsNull() throws Exception {
			given(commonCodeAdminService.create(eq("AMENITY_TYPE"), any()))
				.willReturn(new CommonCodeDetail("WIFI", "무선 인터넷", null, 0, true));

			mockMvc.perform(post(CODES, "amenity_type").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"code\":\"WIFI\",\"name\":\"무선 인터넷\"}"))
				.andExpect(status().isCreated());

			then(commonCodeAdminService).should()
				.create("AMENITY_TYPE", new NewCommonCode("WIFI", "무선 인터넷", null, null, null));
		}

		@ParameterizedTest
		@MethodSource("invalidCodes")
		@DisplayName("필수 값이 없거나 형식·길이가 맞지 않거나 본문이 null이면 400(C001)으로 거절한다")
		void rejectsInvalidCode(String body) throws Exception {
			documentError(mockMvc.perform(post(CODES, "amenity_type").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"필수 값 누락, 코드 형식·50자, 이름 100자·공백만, 설명 255자 위반, 본문 null");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@MethodSource("unreadableCodes")
		@DisplayName("값을 그 형으로 읽지 못하면(32비트를 넘는 정렬 값 포함) 바꿔 받지 않고 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String body, String field) throws Exception {
			documentError(mockMvc.perform(post(CODES, "amenity_type").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))), ErrorType.INVALID_TYPE_VALUE,
				"정렬 값이 32비트를 넘거나 정수가 아님(소수 포함), is_active가 true·false로 읽히지 않음, 코드가 배열·객체임, error.data에 그 필드");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("그룹이 없으면 404(CC001), 같은 그룹에 같은 코드가 있으면 409(CC003)로 응답한다")
		void rejectsMissingGroupOrDuplicateCode() throws Exception {
			willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND)).given(commonCodeAdminService)
				.create(eq("MISSING_GROUP"), any());
			willThrow(new CoreException(ErrorType.COMMON_CODE_DUPLICATE)).given(commonCodeAdminService)
				.create(eq("AMENITY_TYPE"), any());
			String request = "{\"code\":\"WIFI\",\"name\":\"무선 인터넷\"}";

			documentError(mockMvc.perform(post(CODES, "missing_group").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(request)), ErrorType.COMMON_CODE_GROUP_NOT_FOUND,
				"그룹이 없음");
			documentError(mockMvc.perform(post(CODES, "amenity_type").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(request)), ErrorType.COMMON_CODE_DUPLICATE,
				"같은 그룹에 같은 코드가 있음(동시 요청 포함)");
		}
	}

	@Nested
	@DisplayName("공통 코드 수정")
	class UpdateTest {

		static Stream<String> invalidPatches() {
			return Stream.of("{\"name\":\"\"}", "{\"name\":\"" + IDEOGRAPHIC_SPACE + "\"}",
				"{\"name\":\"" + "이".repeat(101) + "\"}", "{\"description\":\"" + "설".repeat(256) + "\"}",
				"null");
		}

		static Stream<Arguments> unreadablePatches() {
			return Stream.of(Arguments.of("{\"sort_order\":2147483648}", "sort_order"),
				Arguments.of("{\"sort_order\":\"\"}", "sort_order"),
				Arguments.of("{\"is_active\":\"invalid\"}", "is_active"));
		}

		@Test
		@DisplayName("그룹은 대문자로 바꾸고 코드는 받은 그대로 넘겨 보낸 값만 바꾼 코드를 응답한다")
		void updatesOnlyGivenValues() throws Exception {
			given(commonCodeAdminService.update(eq("AMENITY_TYPE"), eq("wifi"), any()))
				.willReturn(new CommonCodeDetail("WIFI", "무선 인터넷", "", 0, false));

			mockMvc.perform(patch(CODE, "amenity_type", "wifi").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":null,\"description\":\"\",\"sort_order\":0,\"is_active\":false}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.active").value(is(false)))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(
						parameterWithName("group").description(
							"코드가 속한 그룹 코드. 대문자로 바꾼 뒤 글자가 정확히 같은 것만 찾음(앞뒤 공백·악센트·전각이 다르면 없는 값), 비활성 그룹도 가능"),
						parameterWithName("code")
							.description("수정할 코드. 대문자로 바꾼 뒤 글자가 정확히 같은 것만 찾음(앞뒤 공백·악센트·전각이 다르면 없는 값)")),
					requestFields(
						fieldWithPath("name").optional().type(JsonFieldType.STRING)
							.description("바꿀 표시명. 생략·null이면 유지, 최대 100자, 빈 값·공백만은 불가"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("바꿀 설명. 생략·null이면 유지, 빈 문자열이면 비움, 최대 255자"),
						fieldWithPath("sort_order").optional().type(JsonFieldType.NUMBER)
							.description("바꿀 32비트 정렬 값. 생략·null이면 유지, 0과 음수 가능"),
						fieldWithPath("is_active").optional().type(JsonFieldType.BOOLEAN)
							.description("바꿀 활성 여부. 생략·null이면 유지, false도 실제 변경값")),
					successResponse(codeFields())));

			then(commonCodeAdminService).should()
				.update("AMENITY_TYPE", "wifi", new CommonCodePatch(null, "", 0, false));
		}

		@Test
		@DisplayName("빈 객체도 받아 아무것도 바꾸지 않는 수정으로 넘긴다")
		void acceptsEmptyPatch() throws Exception {
			given(commonCodeAdminService.update(eq("AMENITY_TYPE"), eq("wifi"), any()))
				.willReturn(new CommonCodeDetail("WIFI", "무선 인터넷", null, 1, true));

			mockMvc.perform(patch(CODE, "amenity_type", "wifi").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isOk());

			then(commonCodeAdminService).should()
				.update("AMENITY_TYPE", "wifi", new CommonCodePatch(null, null, null, null));
		}

		@ParameterizedTest
		@MethodSource("invalidPatches")
		@DisplayName("이름이 비었거나 공백뿐이거나 길이·범위를 넘거나 본문이 null이면 400(C001)으로 거절한다")
		void rejectsInvalidPatch(String body) throws Exception {
			documentError(mockMvc.perform(patch(CODE, "amenity_type", "wifi").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body)), ErrorType.INVALID_INPUT_VALUE,
				"이름 빈 값·공백만·100자, 설명 255자 위반, 본문 null");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@MethodSource("unreadablePatches")
		@DisplayName("값을 그 형으로 읽지 못하면(32비트를 넘는 정렬 값 포함) 바꿔 받지 않고 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableValue(String body, String field) throws Exception {
			documentError(mockMvc.perform(patch(CODE, "amenity_type", "wifi").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(jsonPath("$.error.data[0].field").value(is(field))), ErrorType.INVALID_TYPE_VALUE,
				"정렬 값이 32비트를 넘거나 정수가 아님(소수 포함), is_active가 true·false로 읽히지 않음, error.data에 그 필드");

			then(commonCodeAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("그룹이 없으면 404(CC001), 그룹은 있는데 코드가 없으면 404(CC002)로 응답한다")
		void rejectsMissingGroupOrCode() throws Exception {
			willThrow(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND)).given(commonCodeAdminService)
				.update(eq("MISSING_GROUP"), eq("wifi"), any());
			willThrow(new CoreException(ErrorType.COMMON_CODE_NOT_FOUND)).given(commonCodeAdminService)
				.update(eq("AMENITY_TYPE"), eq("missing"), any());

			documentError(mockMvc.perform(patch(CODE, "missing_group", "wifi").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{}")), ErrorType.COMMON_CODE_GROUP_NOT_FOUND,
				"그룹이 없음");
			documentError(mockMvc.perform(patch(CODE, "amenity_type", "missing").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{}")), ErrorType.COMMON_CODE_NOT_FOUND,
				"그룹은 있는데 코드가 없음");
		}
	}
}
