package kr.kro.airbob.core.api.controller;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.clearInvocations;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import kr.kro.airbob.core.domain.member.MemberService;
import kr.kro.airbob.core.domain.wishlist.WishlistService;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.core.support.monitoring.QueryCountMetricRecorder;

/**
 * JSON 요청 본문 읽기 계약(X2 J1·J2·J3·J4·J12)의 API별 대표 사례
 * 모든 JSON 본문 API에 같은 사례를 거는 검사는 CommonErrorsDocumentationTest, 여기는 필드 형마다의 값 표기
 * 거절한 요청은 서비스까지 가지 않음
 */
@DisplayName("JSON 요청 본문 읽기 계약")
class JsonRequestBodyContractTest extends ControllerDocsTest {

	private static final String RESERVATION_UID = "00000000-0000-0000-0000-000000000001";
	private static final String OPERATION_ID = "00000000-0000-0000-0000-000000000002";
	private static final String WISHLISTS = "/api/v1/members/wishlists";
	private static final String WISHLIST_ACCOMMODATIONS = "/api/v1/members/wishlists/1/accommodations";
	private static final String REVIEWS = "/api/v1/accommodations/1/reviews";
	private static final String ACCOMMODATION = "/api/v1/accommodations/1";
	private static final String QUOTES = "/api/v1/reservation-quotes";
	private static final String CHECKOUT = "/api/v1/reservations";
	private static final String CANCEL = "/api/v1/reservations/" + RESERVATION_UID;
	private static final String CONFIRM = "/api/v1/payments/confirm";
	private static final String MARK_NOT_PAID = "/api/v1/admin/payment-operations/" + OPERATION_ID + "/mark-not-paid";
	private static final String RECONCILIATION = "/api/v1/admin/payment-operations/" + OPERATION_ID
		+ "/reconciliation";
	private static final String ROLE = "/api/v1/admin/members/2/role";
	private static final String GROUPS = "/api/v1/admin/common-code-groups";
	private static final String CODES = "/api/v1/admin/common-codes/AMENITY_TYPE";
	private static final String COUPONS = "/api/v1/admin/coupons";
	private static final String COUPON = COUPONS + "/1";
	private static final String QUANTITY = COUPON + "/quantity";
	private static final String SIGNUP = "/api/v1/members";
	private static final String VALID_QUOTE = "\"accommodation_id\":1,\"check_out_date\":\"2027-01-12\",\"guest_count\":2";
	private static final String VALID_CONFIRM = "\"payment_key\":\"tk_x2\",\"order_id\":\"" + RESERVATION_UID
		+ "\",\"amount\":10000";
	private static final String VALID_CREATE_COUPON = "\"name\":\"할인\",\"discount_type\":\"FIXED_AMOUNT\","
		+ "\"discount_value\":1000,\"issue_end_at\":\"2030-01-31T00:00:00Z\",\"usable_from\":\"2030-01-01T00:00:00Z\","
		+ "\"usable_until\":\"2030-02-28T00:00:00Z\",\"is_active\":true,\"total_quantity\":100";

	@Autowired
	private MemberService memberService;

	@Autowired
	private WishlistService wishlistService;

	@Autowired
	private ApplicationContext context;

	@BeforeEach
	void useAdminSession() {
		signInAsAdmin();
		clearInvocations(guardedServices());
	}

	static Stream<Arguments> malformedBodies() {
		return Stream.of(
			Arguments.of("최상위가 배열", WISHLISTS, "[]"),
			Arguments.of("최상위가 문자열", WISHLISTS, "\"여행\""),
			Arguments.of("최상위가 숫자", WISHLIST_ACCOMMODATIONS, "1"),
			Arguments.of("값 뒤의 다른 JSON", WISHLISTS, "{\"name\":\"여행\"} {}"),
			Arguments.of("값 뒤의 쓰레기 문자", WISHLISTS, "{\"name\":\"여행\"} garbage"),
			Arguments.of("값 뒤의 닫는 괄호", WISHLISTS, "{\"name\":\"여행\"}}"),
			Arguments.of("같은 키 두 번", CANCEL,
				"{\"cancel_reason\":\"a\",\"cancel_amount\":1000,\"cancel_amount\":null}"),
			Arguments.of("앞자리 0 숫자", REVIEWS, "{\"rating\":05,\"content\":\"a\"}"),
			Arguments.of("주석", WISHLISTS, "{/* 주석 */\"name\":\"여행\"}"),
			Arguments.of("작은따옴표", WISHLISTS, "{'name':'여행'}"),
			Arguments.of("끝 쉼표", WISHLISTS, "{\"name\":\"여행\",}"),
			Arguments.of("NaN", REVIEWS, "{\"rating\":NaN,\"content\":\"a\"}"),
			Arguments.of("공백뿐인 본문", WISHLISTS, "   "));
	}

	static Stream<Arguments> unknownFields() {
		return Stream.of(
			Arguments.of(CANCEL, "{\"cancel_reason\":\"일정 변경\",\"cancelAmount\":1000}", "cancelAmount"),
			Arguments.of(ACCOMMODATION, "{\"address_info\":{\"postal_code\":\"04524\",\"country\":\"대한민국\","
				+ "\"city\":\"서울\",\"street\":\"세종대로 110\",\"postalCode\":\"1\"}}", "address_info.postalCode"),
			Arguments.of(ACCOMMODATION, "{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":1,\"x\":1}]}",
				"amenity_infos[0].x"),
			Arguments.of(WISHLISTS, "{\"name\":\"여행\",\"member_id\":2}", "member_id"),
			Arguments.of(WISHLISTS, "{\"name\":\"여행\",\"memberId\":2}", "memberId"),
			Arguments.of(QUOTES, "{" + VALID_QUOTE + ",\"check_in_date\":\"2027-01-10\",\"guest_id\":2}", "guest_id"));
	}

	static Stream<Arguments> unreadableValues() {
		return Stream.of(
			// 객체·목록 자리
			Arguments.of("객체 자리의 문자열", HttpMethod.PATCH, ACCOMMODATION, "{\"address_info\":\"서울\"}",
				"address_info"),
			Arguments.of("목록 자리의 객체 하나", HttpMethod.PATCH, ACCOMMODATION,
				"{\"amenity_infos\":{\"name\":\"WIFI\",\"count\":1}}", "amenity_infos"),
			Arguments.of("목록 원소 자리의 문자열", HttpMethod.PATCH, ACCOMMODATION, "{\"amenity_infos\":[\"WIFI\"]}",
				"amenity_infos[0]"),
			Arguments.of("목록 원소 안의 소수", HttpMethod.PATCH, ACCOMMODATION,
				"{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":1.5}]}", "amenity_infos[0].count"),
			// 정수
			Arguments.of("정수 자리의 소수", HttpMethod.POST, WISHLIST_ACCOMMODATIONS, "{\"accommodation_id\":101.9}",
				"accommodation_id"),
			Arguments.of("정수 자리의 소수점 0", HttpMethod.POST, REVIEWS, "{\"rating\":5.0,\"content\":\"a\"}", "rating"),
			Arguments.of("정수 자리의 지수", HttpMethod.POST, CONFIRM, "{" + VALID_CONFIRM.replace("10000", "1e4")
				+ ",\"payment_attempt_id\":\"" + RESERVATION_UID + "\"}", "amount"),
			Arguments.of("정수 자리의 숫자 문자열", HttpMethod.POST, REVIEWS, "{\"rating\":\"4\",\"content\":\"a\"}",
				"rating"),
			Arguments.of("정수 자리의 불리언", HttpMethod.PATCH, QUANTITY, "{\"total_quantity\":true}", "total_quantity"),
			Arguments.of("32비트를 넘는 정수", HttpMethod.POST, CODES,
				"{\"code\":\"X1\",\"name\":\"x\",\"sort_order\":2147483648}", "sort_order"),
			Arguments.of("32비트 아래로 넘는 정수", HttpMethod.POST, CODES,
				"{\"code\":\"X4\",\"name\":\"x\",\"sort_order\":-2147483649}", "sort_order"),
			Arguments.of("64비트를 넘는 정수", HttpMethod.POST, CANCEL,
				"{\"cancel_reason\":\"a\",\"cancel_amount\":9223372036854775808}", "cancel_amount"),
			Arguments.of("소수 기대 버전", HttpMethod.POST, RECONCILIATION, "{\"expected_version\":7.9}",
				"expected_version"),
			// 문자열·불리언
			Arguments.of("문자열 자리의 숫자", HttpMethod.POST, CONFIRM, "{\"payment_key\":12345,\"order_id\":\""
				+ RESERVATION_UID + "\",\"amount\":1,\"payment_attempt_id\":\"" + RESERVATION_UID + "\"}",
				"payment_key"),
			Arguments.of("문자열 자리의 불리언", HttpMethod.POST, SIGNUP,
				"{\"nickname\":true,\"email\":\"a@example.invalid\",\"password\":\"password1\"}", "nickname"),
			Arguments.of("불리언 자리의 문자열", HttpMethod.POST, GROUPS,
				"{\"group_code\":\"X\",\"group_name\":\"x\",\"is_active\":\"false\"}", "is_active"),
			Arguments.of("불리언 자리의 숫자", HttpMethod.POST, GROUPS,
				"{\"group_code\":\"X\",\"group_name\":\"x\",\"is_active\":1}", "is_active"),
			// enum
			Arguments.of("역할 자리의 숫자", HttpMethod.PATCH, ROLE, "{\"role\":1,\"reason\":\"x\"}", "role"),
			Arguments.of("역할 자리의 숫자 문자열", HttpMethod.PATCH, ROLE, "{\"role\":\"1\",\"reason\":\"x\"}", "role"),
			Arguments.of("허용값 밖 역할", HttpMethod.PATCH, ROLE, "{\"role\":\"OWNER\",\"reason\":\"x\"}", "role"),
			Arguments.of("소문자 역할", HttpMethod.PATCH, ROLE, "{\"role\":\"admin\",\"reason\":\"x\"}", "role"),
			Arguments.of("앞뒤 공백 역할", HttpMethod.PATCH, ROLE, "{\"role\":\" ADMIN \",\"reason\":\"x\"}", "role"),
			Arguments.of("할인 종류 자리의 숫자", HttpMethod.PATCH, COUPON, "{\"discount_type\":0}", "discount_type"),
			Arguments.of("사유 코드 자리의 숫자", HttpMethod.POST, MARK_NOT_PAID,
				"{\"expected_version\":7,\"reason_code\":0,\"evidence_reference\":\"incident/ABC-123\"}",
				"reason_code"),
			Arguments.of("허용값 밖 사유 코드", HttpMethod.POST, MARK_NOT_PAID,
				"{\"expected_version\":7,\"reason_code\":\"OTHER\",\"evidence_reference\":\"incident/ABC-123\"}",
				"reason_code"),
			// 시각
			Arguments.of("시각 자리의 epoch 초", HttpMethod.POST, COUPONS,
				"{" + VALID_CREATE_COUPON + ",\"issue_start_at\":1893456000}", "issue_start_at"),
			Arguments.of("시각 자리의 1e300", HttpMethod.PATCH, COUPON, "{\"usable_from\":1e300}", "usable_from"),
			Arguments.of("시각 자리의 숫자 문자열", HttpMethod.PATCH, COUPON, "{\"usable_from\":\"1893456000\"}",
				"usable_from"),
			Arguments.of("오프셋 없는 시각", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01T00:00:00\"}",
				"issue_end_at"),
			Arguments.of("콜론 없는 오프셋", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01T00:00:00+0900\"}",
				"issue_end_at"),
			Arguments.of("시 단위 오프셋", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01T00:00:00+09\"}",
				"issue_end_at"),
			Arguments.of("지역 이름이 붙은 시각", HttpMethod.PATCH, COUPON,
				"{\"issue_end_at\":\"2027-01-01T00:00:00+09:00[Asia/Seoul]\"}", "issue_end_at"),
			Arguments.of("날짜만 있는 시각", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01\"}",
				"issue_end_at"),
			Arguments.of("T 대신 공백", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01 00:00:00Z\"}",
				"issue_end_at"),
			Arguments.of("소문자 t·z", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01t00:00:00z\"}",
				"issue_end_at"),
			Arguments.of("초 없는 시각", HttpMethod.PATCH, COUPON, "{\"issue_end_at\":\"2027-01-01T00:00Z\"}",
				"issue_end_at"),
			Arguments.of("10자리 소수 초", HttpMethod.PATCH, COUPON,
				"{\"issue_end_at\":\"2027-01-01T00:00:00.0000000001Z\"}", "issue_end_at"),
			// 날짜
			Arguments.of("날짜 자리의 숫자", HttpMethod.POST, QUOTES, "{" + VALID_QUOTE + ",\"check_in_date\":20270110}",
				"check_in_date"),
			Arguments.of("날짜 자리의 배열", HttpMethod.POST, QUOTES,
				"{" + VALID_QUOTE + ",\"check_in_date\":[2027,1,10]}", "check_in_date"),
			Arguments.of("시각이 붙은 날짜", HttpMethod.POST, QUOTES,
				"{" + VALID_QUOTE + ",\"check_in_date\":\"2027-01-10T10:00:00\"}", "check_in_date"),
			Arguments.of("자릿수가 다른 날짜", HttpMethod.POST, QUOTES,
				"{" + VALID_QUOTE + ",\"check_in_date\":\"2027-1-5\"}", "check_in_date"),
			Arguments.of("없는 날짜", HttpMethod.POST, QUOTES, "{" + VALID_QUOTE + ",\"check_in_date\":\"2027-02-30\"}",
				"check_in_date"),
			// 시간
			Arguments.of("25시", HttpMethod.PATCH, ACCOMMODATION, "{\"check_in_time\":\"25:00\"}", "check_in_time"),
			Arguments.of("시만 있는 시간", HttpMethod.PATCH, ACCOMMODATION, "{\"check_in_time\":\"15\"}", "check_in_time"),
			Arguments.of("소수 초 시간", HttpMethod.PATCH, ACCOMMODATION, "{\"check_in_time\":\"15:00:00.5\"}",
				"check_in_time"),
			Arguments.of("오프셋이 붙은 시간", HttpMethod.PATCH, ACCOMMODATION, "{\"check_in_time\":\"15:00+09:00\"}",
				"check_in_time"),
			Arguments.of("시간 자리의 배열", HttpMethod.PATCH, ACCOMMODATION, "{\"check_in_time\":[15,0]}",
				"check_in_time"),
			Arguments.of("시간 자리의 숫자", HttpMethod.PATCH, ACCOMMODATION, "{\"check_out_time\":1100}",
				"check_out_time"),
			// UUID
			Arguments.of("짧은 UUID", HttpMethod.POST, CHECKOUT, "{\"quote_uid\":\"1-1-1-1-1\"}", "quote_uid"),
			Arguments.of("하이픈 없는 UUID", HttpMethod.POST, CHECKOUT,
				"{\"quote_uid\":\"00000000000000000000000000000001\"}", "quote_uid"),
			Arguments.of("중괄호 UUID", HttpMethod.POST, CHECKOUT,
				"{\"quote_uid\":\"{00000000-0000-0000-0000-000000000001}\"}", "quote_uid"),
			Arguments.of("Base64 UUID", HttpMethod.POST, CHECKOUT, "{\"quote_uid\":\"Ej5FZ+ibEtOkVkJmFBdAAA==\"}",
				"quote_uid"),
			// 문자열이 아닌 자리의 빈 문자열
			Arguments.of("금액 자리의 빈 문자열", HttpMethod.POST, CANCEL,
				"{\"cancel_reason\":\"일정 변경\",\"cancel_amount\":\"\"}", "cancel_amount"),
			Arguments.of("평점 자리의 공백 문자열", HttpMethod.POST, REVIEWS, "{\"rating\":\"  \",\"content\":\"a\"}",
				"rating"),
			Arguments.of("버전 자리의 빈 문자열", HttpMethod.POST, RECONCILIATION, "{\"expected_version\":\"\"}",
				"expected_version"),
			Arguments.of("불리언 자리의 빈 문자열", HttpMethod.PATCH, COUPON, "{\"is_active\":\"\"}", "is_active"),
			Arguments.of("날짜 자리의 빈 문자열", HttpMethod.POST, QUOTES, "{" + VALID_QUOTE + ",\"check_in_date\":\"\"}",
				"check_in_date"),
			Arguments.of("시각 자리의 빈 문자열", HttpMethod.PATCH, COUPON, "{\"issue_start_at\":\"\"}", "issue_start_at"),
			Arguments.of("시간 자리의 빈 문자열", HttpMethod.PATCH, ACCOMMODATION, "{\"check_in_time\":\"\"}",
				"check_in_time"),
			Arguments.of("UUID 자리의 빈 문자열", HttpMethod.POST, CHECKOUT, "{\"quote_uid\":\"\"}", "quote_uid"),
			Arguments.of("enum 자리의 빈 문자열", HttpMethod.PATCH, COUPON, "{\"discount_type\":\"\"}", "discount_type"),
			Arguments.of("객체 자리의 빈 문자열", HttpMethod.PATCH, ACCOMMODATION, "{\"occupancy_policy_info\":\"\"}",
				"occupancy_policy_info"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("malformedBodies")
	@DisplayName("문법·구조가 어긋난 본문은 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsMalformedBodyWithoutFields(String label, String uri, String body) throws Exception {
		mockMvc.perform(request(HttpMethod.POST, uri).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()));

		expectNoServiceCall();
	}

	@ParameterizedTest(name = "{2}")
	@MethodSource("unknownFields")
	@DisplayName("등록되지 않은 필드(회원 ID 필드 포함)는 서비스 호출 없이 400(C001)이고 field는 등록된 부모 이름 뒤에 보낸 키 그대로다")
	void rejectsUnknownFieldWithItsKey(String uri, String body, String field) throws Exception {
		HttpMethod method = uri.equals(ACCOMMODATION) ? HttpMethod.PATCH : HttpMethod.POST;

		mockMvc.perform(request(method, uri).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)))
			.andExpect(jsonPath("$.error.data[0].reason").value(is("등록되지 않은 필드입니다.")));

		expectNoServiceCall();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("unreadableValues")
	@DisplayName("값을 그 필드의 형으로 읽지 못하면 서비스 호출 없이 400(C004)과 그 필드 한 항목으로 답한다")
	void rejectsUnreadableValueWithItsField(String label, HttpMethod method, String uri, String body, String field)
		throws Exception {
		mockMvc.perform(request(method, uri).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_TYPE_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data.length()").value(is(1)))
			.andExpect(jsonPath("$.error.data[0].field").value(is(field)));

		expectNoServiceCall();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidUtf8Bodies")
	@DisplayName("UTF-8로 해석되지 않는 본문은 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsInvalidUtf8(String label, byte[] body) throws Exception {
		mockMvc.perform(request(HttpMethod.POST, WISHLISTS).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()));

		expectNoServiceCall();
	}

	static Stream<Arguments> invalidUtf8Bodies() {
		byte[] prefix = "{\"name\":\"a".getBytes(StandardCharsets.UTF_8);
		byte[] suffix = "b\"}".getBytes(StandardCharsets.UTF_8);
		byte[] inValue = new byte[prefix.length + 1 + suffix.length];
		System.arraycopy(prefix, 0, inValue, 0, prefix.length);
		inValue[prefix.length] = (byte)0xFF;
		System.arraycopy(suffix, 0, inValue, prefix.length + 1, suffix.length);
		byte[] object = "{\"name\":\"여행\"}".getBytes(StandardCharsets.UTF_8);
		byte[] afterValue = new byte[object.length + 1];
		System.arraycopy(object, 0, afterValue, 0, object.length);
		afterValue[object.length] = (byte)0xFF;
		return Stream.of(Arguments.of("문자열 안의 0xFF", inValue), Arguments.of("닫는 괄호 뒤의 0xFF", afterValue));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nonUtf8Signups")
	@DisplayName("charset 없이 보낸 가입 본문의 바이트가 UTF-8이 아니면 서비스 호출 없이 400(C001)이고 error.data는 null이다")
	void rejectsNonUtf8Signup(String label, byte[] body) throws Exception {
		mockMvc.perform(request(HttpMethod.POST, SIGNUP).content(body))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()));

		expectNoServiceCall();
	}

	static Stream<Arguments> nonUtf8Signups() {
		String signup = "{\"nickname\":\"%s\",\"email\":\"docs@example.invalid\",\"password\":\"example-password\"}";
		byte[] utf16 = signup.formatted("여행자").getBytes(StandardCharsets.UTF_16BE);
		byte[] withBom = new byte[utf16.length + 2];
		withBom[0] = (byte)0xFE;
		withBom[1] = (byte)0xFF;
		System.arraycopy(utf16, 0, withBom, 2, utf16.length);
		return Stream.of(
			Arguments.of("BOM 있는 UTF-16", withBom),
			Arguments.of("닉네임 안의 과잉 길이 C0 AF",
				signup.formatted("a\u00C0\u00AFb").getBytes(StandardCharsets.ISO_8859_1)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("nonUtf8Charsets")
	@DisplayName("UTF-8이 아닌 charset을 선언한 JSON 본문은 바이트와 무관하게 서비스 호출 없이 415(C011)이고 error.data는 null이다")
	void rejectsNonUtf8Charset(String label, String contentType, byte[] body) throws Exception {
		mockMvc.perform(request(HttpMethod.POST, WISHLISTS).contentType(contentType).content(body))
			.andExpect(status().isUnsupportedMediaType())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.UNSUPPORTED_MEDIA_TYPE.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()));

		expectNoServiceCall();
	}

	static Stream<Arguments> nonUtf8Charsets() {
		String wishlist = "{\"name\":\"caf\u00E9\"}";
		return Stream.of(
			Arguments.of("ISO-8859-1로 선언하고 UTF-8로 보낸 café(선언대로 읽으면 cafÃ©)", "application/json;charset=ISO-8859-1",
				wishlist.getBytes(StandardCharsets.UTF_8)),
			Arguments.of("ISO-8859-1로 선언하고 ISO-8859-1로 보낸 café", "application/json;charset=ISO-8859-1",
				wishlist.getBytes(StandardCharsets.ISO_8859_1)),
			Arguments.of("UTF-16BE로 선언하고 UTF-16BE로 보낸 café", "application/json;charset=UTF-16BE",
				wishlist.getBytes(StandardCharsets.UTF_16BE)));
	}

	@Test
	@DisplayName("UTF-8이 아닌 charset을 선언해도 본문이 비었으면 415가 아니라 본문 누락의 400(C001)이다")
	void answersMissingBodyForEmptyBodyWithNonUtf8Charset() throws Exception {
		mockMvc.perform(request(HttpMethod.POST, WISHLISTS).contentType("application/json;charset=ISO-8859-1"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.INVALID_INPUT_VALUE.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()));

		expectNoServiceCall();
	}

	@Test
	@DisplayName("서버가 모르는 charset 이름이면 본문이 비어도 Content-Type을 해석하지 못해 415(C011)이다")
	void rejectsEmptyBodyWithUnknownCharset() throws Exception {
		mockMvc.perform(request(HttpMethod.POST, WISHLISTS).contentType("application/json;charset=X-UNKNOWN"))
			.andExpect(status().isUnsupportedMediaType())
			.andExpect(jsonPath("$.error.code").value(is(ErrorType.UNSUPPORTED_MEDIA_TYPE.getCode().name())))
			.andExpect(jsonPath("$.error.data").value(nullValue()));

		expectNoServiceCall();
	}

	@ParameterizedTest
	@ValueSource(strings = {"application/json", "application/json;charset=UTF-8", "application/json;charset=utf-8",
		"application/json;charset=UTF8"})
	@DisplayName("charset이 없거나 UTF-8(별칭 포함)인 JSON 본문은 받아 café를 바꾸지 않고 서비스에 넘긴다")
	void readsUtf8Charsets(String contentType) throws Exception {
		given(wishlistService.createWishlist("caf\u00E9", MEMBER_ID)).willReturn(1L);

		mockMvc.perform(request(HttpMethod.POST, WISHLISTS).contentType(contentType)
			.content("{\"name\":\"caf\u00E9\"}".getBytes(StandardCharsets.UTF_8)))
			.andExpect(status().isCreated());

		then(wishlistService).should().createWishlist("caf\u00E9", MEMBER_ID);
	}

	private MockHttpServletRequestBuilder request(HttpMethod method, String uri) {
		return MockMvcRequestBuilders.request(method, uri).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
			.header("Idempotency-Key", "contract-0001");
	}

	/**
	 * 관리자 확인 호출을 따로 두는 MemberService와 요청마다 쿼리 수를 기록하는 QueryCountMetricRecorder 제외
	 */
	private Object[] guardedServices() {
		return Stream.of(MockedServices.class.getAnnotation(MockitoBean.class).types())
			.filter(type -> type != MemberService.class && type != QueryCountMetricRecorder.class)
			.map(context::getBean)
			.toArray();
	}

	private void expectNoServiceCall() {
		for (Object service : guardedServices()) {
			then(service).shouldHaveNoInteractions();
		}
		then(memberService).should(atMost(1)).isActiveAdmin(MEMBER_ID);
		then(memberService).shouldHaveNoMoreInteractions();
	}
}
