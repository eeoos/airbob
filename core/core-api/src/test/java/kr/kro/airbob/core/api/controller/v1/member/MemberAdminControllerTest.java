package kr.kro.airbob.core.api.controller.v1.member;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.member.MemberAdminService;
import kr.kro.airbob.core.domain.member.MemberRole;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@DisplayName("회원 관리 API")
class MemberAdminControllerTest extends ControllerDocsTest {

	private static final String ROLE = "/api/v1/admin/members/{memberId}/role";

	@Autowired
	private MemberAdminService memberAdminService;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
	}

	@Nested
	@DisplayName("회원 역할 변경")
	class ChangeRoleTest {

		private static String toRoleJson(String role, String reason) {
			return "{\"role\":\"" + role + "\",\"reason\":\"" + reason + "\"}";
		}

		@Test
		@DisplayName("세션의 관리자가 대상 회원의 역할을 바꾸고 대상 ID와 처리 후 역할을 응답한다")
		void changesRoleOfTargetMember() throws Exception {
			given(memberAdminService.changeRole(MEMBER_ID, 20L, MemberRole.ADMIN, "운영 관리자 지정"))
				.willReturn(MemberRole.ADMIN);

			mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("ADMIN", "운영 관리자 지정")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.member_id").value(is(20)))
				.andExpect(jsonPath("$.data.role").value(is("ADMIN")))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(parameterWithName("memberId").description("역할을 바꿀 대상 회원 ID. 요청자는 세션으로 정함")),
					requestFields(
						fieldWithPath("role").description("바꿀 역할. `MEMBER`(일반 회원) 또는 `ADMIN`(관리자)"),
						fieldWithPath("reason").description(
							"변경 사유. 앞뒤의 줄바꿈·공백(전각 공백 포함, U+00A0 같은 줄바꿈 없는 공백 제외)을 지운 뒤 1~255자, 유니코드 공백만은 불가, 같은 역할을 다시 요청할 때도 필수")),
					successResponse(
						fieldWithPath("member_id").description("역할 변경 대상 회원 ID"),
						fieldWithPath("role").description("처리 후 대상 회원의 역할. 이미 같은 역할이면 그대로"))));
		}

		@Test
		@DisplayName("사유의 앞뒤 공백을 지워 넘기고 255자까지 받는다")
		void stripsReasonAndAcceptsMaxLength() throws Exception {
			given(memberAdminService.changeRole(anyLong(), anyLong(), any(), any())).willReturn(MemberRole.ADMIN);

			mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("ADMIN", "  " + "a".repeat(255) + "  ")))
				.andExpect(status().isOk());

			then(memberAdminService).should().changeRole(MEMBER_ID, 20L, MemberRole.ADMIN, "a".repeat(255));
		}

		@Test
		@DisplayName("사유 앞뒤의 줄바꿈과 전각 공백(U+3000)은 지워 넘기고 줄바꿈 없는 공백(U+00A0)은 남긴다")
		void stripsLineBreakAndIdeographicSpaceButKeepsNoBreakSpace() throws Exception {
			given(memberAdminService.changeRole(anyLong(), anyLong(), any(), any())).willReturn(MemberRole.ADMIN);

			mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"ADMIN\",\"reason\":\"\\u3000운영 관리자 지정\\n\"}"))
				.andExpect(status().isOk());
			mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"ADMIN\",\"reason\":\"\\u00A0지정\\u00A0\"}"))
				.andExpect(status().isOk());

			then(memberAdminService).should().changeRole(MEMBER_ID, 20L, MemberRole.ADMIN, "운영 관리자 지정");
			then(memberAdminService).should().changeRole(MEMBER_ID, 20L, MemberRole.ADMIN, "\u00A0지정\u00A0");
		}

		@Test
		@DisplayName("유효한 본문에 회원 ID 필드를 실으면 서비스를 부르지 않고 400(C001)과 member_id 항목으로 거절한다")
		void rejectsMemberIdInBody() throws Exception {
			mockMvc.perform(patch(ROLE, 7).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"ADMIN\",\"reason\":\"지정\",\"member_id\":8}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C001")))
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("member_id")));

			then(memberAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("입력 형식을 대상·자기 강등보다 먼저 검사해, 자기 ID에 빈 사유면 400(C001) reason이고 없는 대상에 읽을 수 없는 역할이면 400(C004) role이다")
		void checksInputBeforeTargetAndSelfDemotion() throws Exception {
			mockMvc.perform(patch(ROLE, MEMBER_ID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("MEMBER", "")))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C001")))
				.andExpect(jsonPath("$.error.data[*].field").value(everyItem(is("reason"))));
			mockMvc.perform(patch(ROLE, 999_999).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("admin", "x")))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error.code").value(is("C004")))
				.andExpect(jsonPath("$.error.data[0].field").value(is("role")));

			then(memberAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"{}", "{\"role\":\"ADMIN\",\"reason\":\"   \"}", "{\"role\":\"ADMIN\"}",
			"{\"reason\":\"운영 관리자 지정\"}", "{\"role\":\"ADMIN\",\"reason\":\"\\u00A0\\u2007\\u202F\"}"})
		@DisplayName("역할이 없고, 사유가 없거나 공백뿐(U+00A0 같은 유니코드 공백 포함)이면 400(C001)으로 거절한다")
		void rejectsInvalidRoleOrReason(String body) throws Exception {
			documentError(mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(body)), ErrorType.INVALID_INPUT_VALUE, "역할 누락, 사유가 없거나 공백뿐이거나 255자 초과");

			then(memberAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"1", "0", "\"1\"", "\"UNKNOWN\"", "\"admin\"", "\"\""})
		@DisplayName("역할이 MEMBER·ADMIN이 아니면 숫자를 선언 순서로 바꾸는 식으로 받지 않고 400(C004)과 role 항목으로 거절한다")
		void rejectsUnreadableRole(String role) throws Exception {
			documentError(mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":" + role + ",\"reason\":\"역할 변경\"}"))
				.andExpect(jsonPath("$.error.data[0].field").value(is("role")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("다음 중 하나여야 합니다: MEMBER, ADMIN"))),
				ErrorType.INVALID_TYPE_VALUE,
				"역할이 MEMBER·ADMIN이 아님(숫자·숫자 문자열·소문자 포함), error.data에 role");

			then(memberAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("사유가 앞뒤 공백을 지운 뒤 255자를 넘으면 400(C001)으로 거절한다")
		void rejectsTooLongReason() throws Exception {
			documentError(mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("ADMIN", "a".repeat(256)))), ErrorType.INVALID_INPUT_VALUE,
				"역할 누락, 사유가 없거나 공백뿐이거나 255자 초과");

			then(memberAdminService).shouldHaveNoInteractions();
		}

		@ParameterizedTest
		@ValueSource(strings = {"abc", "1.5", "0x10"})
		@DisplayName("대상 회원 ID를 10진 정수로 읽을 수 없으면(소수·16진 표기 포함) 400(C004)과 memberId 항목으로 거절한다")
		void rejectsNonNumericMemberId(String memberId) throws Exception {
			documentError(mockMvc.perform(patch(ROLE, memberId).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("MEMBER", "관리자 권한 회수")))
				.andExpect(jsonPath("$.error.data[0].field").value(is("memberId"))),
				ErrorType.INVALID_TYPE_VALUE, "memberId가 숫자가 아님");

			then(memberAdminService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("대상 회원이 없거나 탈퇴·휴면 상태면 404(M001)로 응답한다")
		void rejectsUnavailableTarget() throws Exception {
			willThrow(new CoreException(ErrorType.MEMBER_NOT_FOUND)).given(memberAdminService)
				.changeRole(MEMBER_ID, 20L, MemberRole.MEMBER, "관리자 권한 회수");

			documentError(mockMvc.perform(patch(ROLE, 20).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("MEMBER", "관리자 권한 회수"))), ErrorType.MEMBER_NOT_FOUND, "대상 회원이 없거나 탈퇴·휴면 상태");
		}

		@Test
		@DisplayName("자신을 MEMBER로 바꾸면 409(M007)로 응답한다")
		void rejectsSelfDemotion() throws Exception {
			willThrow(new CoreException(ErrorType.MEMBER_ROLE_CHANGE_NOT_ALLOWED)).given(memberAdminService)
				.changeRole(MEMBER_ID, MEMBER_ID, MemberRole.MEMBER, "관리자 권한 회수");

			documentError(mockMvc.perform(patch(ROLE, MEMBER_ID).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content(toRoleJson("MEMBER", "관리자 권한 회수"))), ErrorType.MEMBER_ROLE_CHANGE_NOT_ALLOWED,
				"자신을 MEMBER로 변경");
		}
	}
}
