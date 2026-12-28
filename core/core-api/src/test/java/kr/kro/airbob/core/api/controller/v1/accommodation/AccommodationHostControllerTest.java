package kr.kro.airbob.core.api.controller.v1.accommodation;

import static kr.kro.airbob.test.api.RestDocsUtils.documentHandler;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch;
import static org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post;
import static org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath;
import static org.springframework.restdocs.payload.PayloadDocumentation.requestFields;
import static org.springframework.restdocs.request.RequestDocumentation.parameterWithName;
import static org.springframework.restdocs.request.RequestDocumentation.pathParameters;
import static org.springframework.restdocs.request.RequestDocumentation.queryParameters;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.restdocs.payload.JsonFieldType;
import org.springframework.restdocs.request.ParameterDescriptor;
import org.springframework.test.web.servlet.ResultActions;

import kr.kro.airbob.core.api.controller.ControllerDocsTest;
import kr.kro.airbob.core.domain.accommodation.AccommodationCommandService;
import kr.kro.airbob.core.domain.accommodation.AccommodationDetailSnapshot;
import kr.kro.airbob.core.domain.accommodation.AccommodationImageService;
import kr.kro.airbob.core.domain.accommodation.AccommodationPatch;
import kr.kro.airbob.core.domain.accommodation.AccommodationQueryService;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.AccommodationUpdate;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetail;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationDetailProjection;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationPage;
import kr.kro.airbob.core.domain.accommodation.HostAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.NewAddress;
import kr.kro.airbob.core.domain.accommodation.NewAmenity;
import kr.kro.airbob.core.domain.accommodation.NewOccupancyPolicy;
import kr.kro.airbob.core.domain.image.ImageUpload;
import kr.kro.airbob.core.domain.image.ImageUploads;
import kr.kro.airbob.core.domain.image.NewImageUpload;
import kr.kro.airbob.core.domain.image.StoredImage;
import kr.kro.airbob.core.support.cursor.dto.CursorData;
import kr.kro.airbob.core.support.cursor.dto.CursorResponse;
import kr.kro.airbob.core.support.cursor.util.CursorEncoder;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import tools.jackson.databind.ObjectMapper;

@DisplayName("숙소 관리 API")
class AccommodationHostControllerTest extends ControllerDocsTest {

	private static final String ACCOMMODATIONS = "/api/v1/accommodations";
	private static final String ACCOMMODATION = ACCOMMODATIONS + "/{accommodationId}";
	private static final String PUBLISH = ACCOMMODATION + "/publish";
	private static final String UNPUBLISH = ACCOMMODATION + "/unpublish";
	private static final String IMAGES = ACCOMMODATION + "/images";
	private static final String IMAGE = IMAGES + "/{imageId}";
	private static final String IMAGE_UPLOADS = IMAGES + "/uploads";
	private static final String HOST_ACCOMMODATIONS = "/api/v1/profile/host/accommodations";
	private static final String HOST_ACCOMMODATION = HOST_ACCOMMODATIONS + "/{accommodationId}";
	private static final String IDEOGRAPHIC_SPACE = "　";

	@Autowired
	private AccommodationCommandService accommodationCommandService;
	@Autowired
	private AccommodationImageService accommodationImageService;
	@Autowired
	private AccommodationQueryService accommodationQueryService;
	@Autowired
	private ObjectMapper objectMapper;

	private static ParameterDescriptor accommodationIdParameter() {
		return parameterWithName("accommodationId").description("본인 소유 숙소 ID. 숙소 초안 생성 응답의 id");
	}

	@Nested
	@DisplayName("숙소 초안 생성")
	class RegisterAccommodationTest {

		@Test
		@DisplayName("세션 회원 소유의 초안을 만들고 201과 숙소 ID를 Location 헤더 없이 응답한다")
		void createsDraft() throws Exception {
			given(accommodationCommandService.createAccommodation(MEMBER_ID)).willReturn(101L);

			mockMvc.perform(post(ACCOMMODATIONS).cookie(SESSION))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(101)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(),
					successResponse(fieldWithPath("id").description("만든 숙소 ID. 수정·이미지·게시 경로의 accommodationId에 사용"))));
		}

		@Test
		@DisplayName("세션은 유효하지만 세션 회원이 없거나 활성 상태가 아니면 401(M004)로 응답한다")
		void rejectsInactiveMember() throws Exception {
			willThrow(new CoreException(ErrorType.UNAUTHORIZED_ACCESS)).given(accommodationCommandService)
				.createAccommodation(MEMBER_ID);

			documentError(mockMvc.perform(post(ACCOMMODATIONS).cookie(SESSION)), ErrorType.UNAUTHORIZED_ACCESS,
				"세션은 유효하지만 세션 회원이 없거나 활성 상태가 아님");
		}
	}

	@Nested
	@DisplayName("숙소 수정")
	class UpdateAccommodationTest {

		private static final AccommodationUpdate UNCHANGED = new AccommodationUpdate(
			new AccommodationPatch(null, null, null, null, null, null, null), null, null, null);

		static Stream<Arguments> invalidUpdates() {
			Stream<Arguments> simple = Stream.of(
				Arguments.of("공백만 있는 이름", "{\"name\":\"   \"}"),
				Arguments.of("전각 공백만 있는 이름", "{\"name\":\"" + IDEOGRAPHIC_SPACE + "\"}"),
				Arguments.of("NEL(U+0085)만 있는 이름", "{\"name\":\"\u0085\"}"),
				Arguments.of("51자 이름", "{\"name\":\"" + "이".repeat(51) + "\"}"),
				Arguments.of("공백만 있는 설명", "{\"description\":\" \\n \\t \"}"),
				Arguments.of("유니코드 공백만 있는 설명", "{\"description\":\"\u00A0\u2003\"}"),
				Arguments.of("5001자 설명", "{\"description\":\"" + "설".repeat(5001) + "\"}"),
				Arguments.of("0원 기본 요금", "{\"base_price\":0}"),
				Arguments.of("음수 기본 요금", "{\"base_price\":-1}"),
				Arguments.of("10000001원 기본 요금", "{\"base_price\":10000001}"),
				Arguments.of("지원하지 않는 통화", "{\"currency\":\"USD\"}"),
				Arguments.of("빈 통화", "{\"currency\":\"\"}"),
				Arguments.of("51자 유형", "{\"type\":\"" + "A".repeat(51) + "\"}"),
				Arguments.of("주소 필수값 누락", "{\"address_info\":{\"country\":\"대한민국\"}}"),
				Arguments.of("13자 우편번호",
					"{\"address_info\":{\"postal_code\":\"" + "1".repeat(13)
						+ "\",\"country\":\"대한민국\",\"city\":\"서울\",\"street\":\"가상로 123\"}}"),
				Arguments.of("일부만 있는 인원 정책", "{\"occupancy_policy_info\":{\"max_occupancy\":2}}"),
				Arguments.of("0명 최대 수용 인원",
					"{\"occupancy_policy_info\":{\"max_occupancy\":0,\"infant_occupancy\":0,\"pet_occupancy\":0}}"),
				Arguments.of("음수 유아 수용 인원",
					"{\"occupancy_policy_info\":{\"max_occupancy\":1,\"infant_occupancy\":-1,\"pet_occupancy\":0}}"),
				Arguments.of("음수 반려동물 수용 수",
					"{\"occupancy_policy_info\":{\"max_occupancy\":1,\"infant_occupancy\":0,\"pet_occupancy\":-1}}"),
				Arguments.of("null 편의시설 항목", "{\"amenity_infos\":[null]}"),
				Arguments.of("편의시설 이름 누락", "{\"amenity_infos\":[{\"count\":1}]}"),
				Arguments.of("편의시설 개수 누락", "{\"amenity_infos\":[{\"name\":\"WIFI\"}]}"),
				Arguments.of("음수 편의시설 개수", "{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":-1}]}"),
				Arguments.of("0개 편의시설 개수", "{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":0}]}"),
				Arguments.of("null 본문", "null"));
			Stream<Arguments> longAddresses = Stream.of("country", "state", "city", "district", "street", "detail")
				.map(field -> Arguments.of("256자 주소 " + field, "{\"address_info\":{\"postal_code\":\"03000\","
					+ "\"country\":\"대한민국\",\"city\":\"서울\",\"street\":\"가상로 123\",\"" + field + "\":\""
					+ "a".repeat(256) + "\"}}"));
			return Stream.concat(simple, longAddresses);
		}

		static Stream<Arguments> unreadableUpdates() {
			return Stream.of(
				Arguments.of("시간 형식이 아닌 체크인 시간", "{\"check_in_time\":\"3pm\"}", "check_in_time"),
				Arguments.of("빈 체크아웃 시간", "{\"check_out_time\":\"\"}", "check_out_time"),
				Arguments.of("숫자가 아닌 기본 요금", "{\"base_price\":\"abc\"}", "base_price"),
				Arguments.of("소수 기본 요금", "{\"base_price\":100000.5}", "base_price"),
				Arguments.of("주소 자리의 문자열", "{\"address_info\":\"서울\"}", "address_info"),
				Arguments.of("편의시설 목록 자리의 객체 하나", "{\"amenity_infos\":{\"name\":\"WIFI\",\"count\":1}}",
					"amenity_infos"),
				Arguments.of("소수 편의시설 개수", "{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":1.5}]}",
					"amenity_infos[0].count"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND), ErrorType.ACCOMMODATION_NOT_FOUND,
					"숙소가 없거나 삭제됐거나 다른 회원의 것"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_INVALID_TYPE),
					ErrorType.ACCOMMODATION_INVALID_TYPE,
					"type이 ACCOMMODATION_TYPE의 활성 코드가 아님"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_LOCATION_RESOLUTION_FAILED),
					ErrorType.ACCOMMODATION_LOCATION_RESOLUTION_FAILED, "주소로 좌표나 시간대를 찾지 못함"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_LOCATION_SERVICE_UNAVAILABLE),
					ErrorType.ACCOMMODATION_LOCATION_SERVICE_UNAVAILABLE,
					"주소를 좌표로 바꾸는 외부 서비스가 응답하지 않거나 거절함, 주소는 그대로이고 같은 요청을 다시 보낼 수 있음"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION),
					ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION,
					"체크아웃 시각이 지나지 않은 유효 예약이나 만료 전 HOLD가 있는데 체크인·체크아웃 시간, 시간대, 나라·주·도시 중 하나가 바뀜"),
				Arguments.of(new CoreException(ErrorType.COMMON_CODE_GROUP_NOT_FOUND),
					ErrorType.COMMON_CODE_GROUP_NOT_FOUND,
					"ACCOMMODATION_TYPE이나 AMENITY_TYPE 공통 코드 그룹이 없음"));
		}

		@Test
		@DisplayName("모든 항목을 보내면 시각과 주소·편의시설·인원 정책을 도메인 수정 값으로 넘기고 data를 null로 응답한다")
		void updatesAllFields() throws Exception {
			mockMvc
				.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content("""
					{"name":"도심 속 작은 숙소","description":"대중교통으로 이동하기 편리한 숙소입니다.\\n역에서 걸어서 5분입니다.","base_price":100000,
					"currency":"KRW","type":"APARTMENT","check_in_time":"15:00","check_out_time":"11:00:00",
					"address_info":{"postal_code":"03000","country":"대한민국","state":"서울특별시","city":"서울",
					"district":"종로구","street":"가상로 123","detail":"101호"},
					"amenity_infos":[{"name":"WIFI","count":1},{"name":"parking","count":2}],
					"occupancy_policy_info":{"max_occupancy":4,"infant_occupancy":1,"pet_occupancy":0}}"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					requestFields(
						fieldWithPath("name").optional().type(JsonFieldType.STRING)
							.description("숙소 이름. 1~50자, 공백만은 불가(유니코드 공백 포함)"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING)
							.description("숙소 설명. 1~5000자, 공백만은 불가"),
						fieldWithPath("base_price").optional().type(JsonFieldType.NUMBER)
							.description("1박 기본 요금(원). 1~10,000,000의 JSON 정수"),
						fieldWithPath("currency").optional().type(JsonFieldType.STRING).description("통화. 현재 KRW만 가능"),
						fieldWithPath("type").optional().type(JsonFieldType.STRING)
							.description("숙소 유형. ACCOMMODATION_TYPE 공통 코드의 활성 code, 최대 50자, 대문자로 저장"),
						fieldWithPath("check_in_time").optional().type(JsonFieldType.STRING)
							.description("숙소 현지 체크인 시간. HH:mm 또는 HH:mm:ss 문자열, 체크아웃 시간보다 이르면 안 됨"),
						fieldWithPath("check_out_time").optional().type(JsonFieldType.STRING)
							.description("숙소 현지 체크아웃 시간. HH:mm 또는 HH:mm:ss 문자열, 체크인 시간보다 늦으면 안 됨"),
						fieldWithPath("address_info").optional().type(JsonFieldType.OBJECT)
							.description(
								"주소 전체 교체. 생략하거나 null인 선택 항목(state·district·detail)은 비워지므로 유지할 값도 함께 보냄, 좌표와 시간대는 서버가 이 주소로 계산"),
						fieldWithPath("address_info.postal_code").description("우편번호. 1~12자, address_info를 보내면 필수"),
						fieldWithPath("address_info.country").description("국가. 최대 255자, address_info를 보내면 필수"),
						fieldWithPath("address_info.state").optional().type(JsonFieldType.STRING)
							.description("시·도 또는 주. 최대 255자"),
						fieldWithPath("address_info.city").description("도시. 최대 255자, address_info를 보내면 필수"),
						fieldWithPath("address_info.district").optional().type(JsonFieldType.STRING)
							.description("구·군. 최대 255자"),
						fieldWithPath("address_info.street")
							.description("도로명 주소. 최대 255자, address_info를 보내면 필수, 예시는 가상 주소"),
						fieldWithPath("address_info.detail").optional().type(JsonFieldType.STRING)
							.description("상세 주소. 최대 255자"),
						fieldWithPath("amenity_infos").optional().type(JsonFieldType.ARRAY)
							.description("편의시설 전체 교체. 최대 100개, 배열만 받음(객체 하나는 불가), []이면 모두 삭제, null 원소는 불가"),
						fieldWithPath("amenity_infos[].name")
							.description(
								"AMENITY_TYPE 공통 코드의 활성 code(표시명 아님). 1~50자, 대문자로 맞춰 저장, 대소문자만 다른 것을 포함해 같은 코드를 두 번 보낼 수 없음"),
						fieldWithPath("amenity_infos[].count")
							.description("개수. 1 이상의 JSON 정수"),
						fieldWithPath("occupancy_policy_info").optional().type(JsonFieldType.OBJECT)
							.description("수용 인원 정책 전체 교체"),
						fieldWithPath("occupancy_policy_info.max_occupancy")
							.description("최대 수용 인원. 1 이상, occupancy_policy_info를 보내면 필수"),
						fieldWithPath("occupancy_policy_info.infant_occupancy")
							.description("유아 수용 인원. 0 이상, 허용하지 않으면 0, occupancy_policy_info를 보내면 필수"),
						fieldWithPath("occupancy_policy_info.pet_occupancy")
							.description("반려동물 수용 수. 0 이상, 허용하지 않으면 0, occupancy_policy_info를 보내면 필수")),
					emptySuccessResponse()));

			then(accommodationCommandService).should().updateAccommodation(101L, new AccommodationUpdate(
				new AccommodationPatch("도심 속 작은 숙소", "대중교통으로 이동하기 편리한 숙소입니다.\n역에서 걸어서 5분입니다.", 100000L,
					"KRW", "APARTMENT",
					LocalTime.of(15, 0), LocalTime.of(11, 0)),
				new NewAddress("03000", "대한민국", "서울특별시", "서울", "종로구", "가상로 123", "101호"),
				List.of(new NewAmenity("WIFI", 1), new NewAmenity("parking", 2)),
				new NewOccupancyPolicy(4, 1, 0)), MEMBER_ID);
		}

		@ParameterizedTest(name = "{0}")
		@ValueSource(strings = {"{}", "{\"name\":null,\"description\":null,\"base_price\":null,\"currency\":null,"
			+ "\"type\":null,\"check_in_time\":null,\"check_out_time\":null,\"address_info\":null,"
			+ "\"amenity_infos\":null,\"occupancy_policy_info\":null}"})
		@DisplayName("생략하거나 null인 항목은 모두 null로 넘겨 기존 값을 유지하게 한다")
		void passesOmittedAndNullFieldsAsNull(String body) throws Exception {
			mockMvc
				.perform(
					patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk());

			then(accommodationCommandService).should().updateAccommodation(101L, UNCHANGED, MEMBER_ID);
		}

		@Test
		@DisplayName("빈 편의시설 목록은 빈 목록으로 넘겨 편의시설만 모두 지우게 한다")
		void passesEmptyAmenityListToClearAmenities() throws Exception {
			mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"amenity_infos\":[]}"))
				.andExpect(status().isOk());

			then(accommodationCommandService).should().updateAccommodation(101L,
				new AccommodationUpdate(UNCHANGED.patch(), null, List.of(), null), MEMBER_ID);
		}

		@Test
		@DisplayName("편의시설이 100개를 넘으면 항목마다의 오류를 쌓지 않고 개수 오류 하나로 400(C001) 응답한다")
		void rejectsTooManyAmenitiesWithoutValidatingItems() throws Exception {
			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content("{\"name\":\" \",\"amenity_infos\":[" + "{},".repeat(100) + "{}]}"))
					.andExpect(jsonPath("$.error.data.length()", is(1)))
					.andExpect(jsonPath("$.error.data[0].field", is("amenity_infos")))
					.andExpect(jsonPath("$.error.data[0].reason", is("100개 이하여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE,
				"편의시설 100개 초과(다른 항목은 검증하지 않고 error.data에 amenity_infos 한 항목)");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("서로 다른 편의시설 100개까지는 받는다")
		void acceptsUpToMaxAmenities() throws Exception {
			String amenities = IntStream.rangeClosed(1, 100)
				.mapToObj(index -> "{\"name\":\"AMENITY_" + index + "\",\"count\":1}")
				.collect(Collectors.joining(","));

			mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"amenity_infos\":[" + amenities + "]}"))
				.andExpect(status().isOk());

			then(accommodationCommandService).should().updateAccommodation(eq(101L),
				argThat(update -> update.amenities().size() == 100), eq(MEMBER_ID));
		}

		@Test
		@DisplayName("길이·범위의 경계값은 받아 그대로 서비스에 넘긴다")
		void acceptsBoundaryValues() throws Exception {
			String street = "a".repeat(255);

			mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"" + "이".repeat(50) + "\",\"description\":\"" + "설".repeat(5000)
					+ "\",\"base_price\":10000000,\"address_info\":{\"postal_code\":\"" + "1".repeat(12)
					+ "\",\"country\":\"대한민국\",\"city\":\"서울\",\"street\":\"" + street
					+ "\"},\"occupancy_policy_info\":{\"max_occupancy\":1,\"infant_occupancy\":0,"
					+ "\"pet_occupancy\":0}}"))
				.andExpect(status().isOk());
			mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
				.content("{\"base_price\":1}"))
				.andExpect(status().isOk());

			then(accommodationCommandService).should().updateAccommodation(eq(101L),
				argThat(update -> update.patch().basePrice() == 10_000_000L
					&& update.address().street().equals(street)
					&& update.occupancyPolicy().maxOccupancy() == 1),
				eq(MEMBER_ID));
			then(accommodationCommandService).should().updateAccommodation(eq(101L),
				argThat(update -> Long.valueOf(1L).equals(update.patch().basePrice())), eq(MEMBER_ID));
		}

		@Test
		@DisplayName("대소문자만 다른 편의시설을 두 번 보내면 서비스 호출 없이 400(C001)과 뒤 항목의 위치로 거절한다")
		void rejectsDuplicateAmenity() throws Exception {
			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content("{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":1},{\"name\":\"TV\",\"count\":1},"
						+ "{\"name\":\"wifi\",\"count\":2}]}"))
					.andExpect(jsonPath("$.error.data.length()", is(1)))
					.andExpect(jsonPath("$.error.data[0].field", is("amenity_infos[2].name")))
					.andExpect(jsonPath("$.error.data[0].reason", is("같은 편의시설을 두 번 보낼 수 없습니다."))),
				ErrorType.INVALID_INPUT_VALUE,
				"같은 편의시설(대소문자 무시)을 두 번 보냄, error.data에 뒤에 나온 항목의 amenity_infos[i].name");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("쓸 수 없는 편의시설 코드면 400(A007)과 그 항목 모두의 위치를 error.data로 응답한다")
		void rejectsInvalidAmenity() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_INVALID_AMENITY,
				List.of(new ErrorField("amenity_infos[1].name", "사용할 수 없는 편의시설입니다."))))
				.given(accommodationCommandService).updateAccommodation(eq(101L), any(), eq(MEMBER_ID));

			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(
						"{\"amenity_infos\":[{\"name\":\"WIFI\",\"count\":1},{\"name\":\"NO_SUCH\",\"count\":1}]}"))
					.andExpect(jsonPath("$.error.data.length()", is(1)))
					.andExpect(jsonPath("$.error.data[0].field", is("amenity_infos[1].name")))
					.andExpect(jsonPath("$.error.data[0].reason", is("사용할 수 없는 편의시설입니다."))),
				ErrorType.ACCOMMODATION_INVALID_AMENITY,
				"amenity_infos[].name이 AMENITY_TYPE의 활성 코드가 아님(저장돼 있던 코드가 비활성이 된 경우 포함), error.data에 그런 항목 모두의 amenity_infos[i].name");
		}

		@Test
		@DisplayName("체크아웃 시간이 체크인 시간보다 늦으면 400(A012)과 보낸 시간 필드를 error.data로 응답한다")
		void rejectsCheckOutAfterCheckIn() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN,
				List.of(new ErrorField("check_in_time", "체크아웃 시간보다 이를 수 없습니다."))))
				.given(accommodationCommandService).updateAccommodation(eq(101L), any(), eq(MEMBER_ID));

			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content("{\"check_in_time\":\"10:00\"}"))
					.andExpect(jsonPath("$.error.data.length()", is(1)))
					.andExpect(jsonPath("$.error.data[0].field", is("check_in_time")))
					.andExpect(jsonPath("$.error.data[0].reason", is("체크아웃 시간보다 이를 수 없습니다."))),
				ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN,
				"수정 뒤의 체크아웃 시간이 체크인 시간보다 늦음(같은 시간은 받음), error.data의 field는 체크아웃 시간을 보냈으면 check_out_time, 체크인 시간만 보냈으면 check_in_time");
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidUpdates")
		@DisplayName("길이·형식·범위가 맞지 않거나 필수 하위 항목이 없으면 서비스 호출 없이 400(C001)으로 거절한다")
		void rejectsInvalidUpdate(String label, String body) throws Exception {
			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(body)),
				ErrorType.INVALID_INPUT_VALUE,
				"이름·설명이 공백만(유니코드 공백 포함), 이름 50자·설명 5000자·유형 50자·우편번호 12자·주소 항목 255자 초과, 요금 1 미만·10000000 초과, KRW 아닌 통화, 주소·인원 정책 하위 필수값 누락과 범위, 편의시설 null 원소·이름·개수 누락·개수 0 이하, 본문 null");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("unreadableUpdates")
		@DisplayName("값을 그 형으로 읽지 못하면 바꿔 받지 않고 서비스 호출 없이 400(C004)과 그 필드의 JSON 경로로 거절한다")
		void rejectsUnreadableValue(String label, String body, String field) throws Exception {
			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(body)).andExpect(jsonPath("$.error.data[0].field").value(is(field))),
				ErrorType.INVALID_TYPE_VALUE,
				"값을 그 형으로 읽지 못함(HH:mm·HH:mm:ss가 아닌 시간, 정수가 아닌 요금·개수, 객체·목록 자리의 다른 값), error.data에 그 필드");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(accommodationCommandService).updateAccommodation(eq(101L), any(), eq(MEMBER_ID));

			documentError(
				mockMvc.perform(patch(ACCOMMODATION, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content("{\"type\":\"APARTMENT\"}")),
				expected, situation);
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(patch(ACCOMMODATION, "abc").cookie(SESSION)
				.contentType(MediaType.APPLICATION_JSON).content("{}")), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("숙소 게시")
	class PublishAccommodationTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND), ErrorType.ACCOMMODATION_NOT_FOUND,
					"숙소가 없거나 삭제됐거나 다른 회원의 것"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_IMAGE_COUNT_TOO_LOW),
					ErrorType.ACCOMMODATION_IMAGE_COUNT_TOO_LOW, "이미지가 한 장도 없음"));
		}

		@Test
		@DisplayName("본문 없이 게시하고 data를 null로 응답한다")
		void publishes() throws Exception {
			mockMvc.perform(patch(PUBLISH, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					emptySuccessResponse()));

			then(accommodationCommandService).should().publishAccommodation(101L, MEMBER_ID);
		}

		@Test
		@DisplayName("게시에 필요한 정보가 없으면 400(A009)과 빠진 항목 모두의 JSON 이름·이유를 error.data로 응답한다")
		void rejectsMissingPublishingField() throws Exception {
			willThrow(new CoreException(ErrorType.PUBLISHING_VALIDATION_FAILED,
				List.of(new ErrorField("address_info", "우편번호·국가·도시·도로명을 모두 입력해야 합니다."),
					new ErrorField("check_in_time", "필수 입력 항목입니다."))))
				.given(accommodationCommandService).publishAccommodation(101L, MEMBER_ID);

			documentError(mockMvc.perform(patch(PUBLISH, 101).cookie(SESSION))
				.andExpect(jsonPath("$.error.data.length()").value(is(2)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("address_info")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("우편번호·국가·도시·도로명을 모두 입력해야 합니다.")))
				.andExpect(jsonPath("$.error.data[1].field").value(is("check_in_time"))),
				ErrorType.PUBLISHING_VALIDATION_FAILED,
				"이름·설명·주소(좌표·시간대 포함)·1원 이상 요금·유형·인원 정책·체크인·체크아웃 시간 중 빠지거나 맞지 않는 것이 있음, error.data에 그 항목 모두(수정 요청의 JSON 이름)");
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(accommodationCommandService).publishAccommodation(101L, MEMBER_ID);

			documentError(mockMvc.perform(patch(PUBLISH, 101).cookie(SESSION)), expected, situation);
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(patch(PUBLISH, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("숙소 게시 중단")
	class UnpublishAccommodationTest {

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND), ErrorType.ACCOMMODATION_NOT_FOUND,
					"숙소가 없거나 삭제됐거나 다른 회원의 것"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_NOT_PUBLISHED),
					ErrorType.ACCOMMODATION_NOT_PUBLISHED,
					"게시한 적 없는 초안(DRAFT), 이미 게시 중단한 숙소는 200"));
		}

		@Test
		@DisplayName("본문 없이 게시를 중단하고 data를 null로 응답한다")
		void unpublishes() throws Exception {
			mockMvc.perform(patch(UNPUBLISH, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					emptySuccessResponse()));

			then(accommodationCommandService).should().unpublishAccommodation(101L, MEMBER_ID);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(accommodationCommandService).unpublishAccommodation(101L, MEMBER_ID);

			documentError(mockMvc.perform(patch(UNPUBLISH, 101).cookie(SESSION)), expected, situation);
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(patch(UNPUBLISH, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("숙소 삭제")
	class DeleteAccommodationTest {

		@Test
		@DisplayName("숙소를 논리 삭제하고 data를 null로 응답한다")
		void deletes() throws Exception {
			mockMvc.perform(delete(ACCOMMODATION, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					emptySuccessResponse()));

			then(accommodationCommandService).should().deleteAccommodation(101L, MEMBER_ID);
		}

		@Test
		@DisplayName("없거나 이미 삭제됐거나 다른 회원의 숙소면 404(A001)로 응답한다")
		void rejectsUnavailableAccommodation() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(accommodationCommandService)
				.deleteAccommodation(101L, MEMBER_ID);

			documentError(mockMvc.perform(delete(ACCOMMODATION, 101).cookie(SESSION)),
				ErrorType.ACCOMMODATION_NOT_FOUND, "숙소가 없거나 이미 삭제됐거나 다른 회원의 것");
		}

		@Test
		@DisplayName("진행 중이거나 예정된 예약이 있으면 409(A010)로 응답한다")
		void rejectsAccommodationWithReservations() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION))
				.given(accommodationCommandService).deleteAccommodation(101L, MEMBER_ID);

			documentError(mockMvc.perform(delete(ACCOMMODATION, 101).cookie(SESSION)),
				ErrorType.ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION,
				"체크아웃 시각이 지나지 않은 유효 예약(PAYMENT_PROCESSING, CONFIRMED, CANCELLATION_PENDING, CANCELLATION_FAILED)이나 만료 전 HOLD가 있음, 새 예약만 막으려면 게시 중단");
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(delete(ACCOMMODATION, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationCommandService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("숙소 이미지 업로드 주소 발급")
	class IssueAccommodationImageUploadsTest {

		private static final String VALID_FILES = """
			{"files":[{"content_type":"image/png","size":348160},{"content_type":"image/jpeg","size":1048576}]}
			""";

		static Stream<Arguments> invalidFiles() {
			return Stream.of(
				Arguments.of("{}", "files"),
				Arguments.of("{\"files\":[]}", "files"),
				Arguments.of("{\"files\":[null]}", "files[0]"),
				Arguments.of("{\"files\":[{\"size\":1}]}", "files[0].content_type"),
				Arguments.of("{\"files\":[{\"content_type\":\"image/png\"}]}", "files[0].size"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.ACCOMMODATION_NOT_FOUND, "숙소가 없거나 삭제됐거나 다른 회원의 것"),
				Arguments.of(ErrorType.EMPTY_IMAGE_FILE, "size가 1보다 작은 파일이 있음"),
				Arguments.of(ErrorType.INVALID_IMAGE_FORMAT, "content_type이 image/jpeg·image/png가 아닌 파일이 있음"),
				Arguments.of(ErrorType.UPLOAD_SIZE_EXCEEDED, "size가 10MiB(10,485,760)를 넘는 파일이 있음"),
				Arguments.of(ErrorType.IMAGE_LIMIT_EXCEEDED, "이번 파일까지 더하면 숙소의 이미지가 30장을 넘음"));
		}

		@Test
		@DisplayName("파일들의 형식과 크기를 보낸 순서로 넘기고 200과 같은 순서의 업로드 주소, UTC 만료 시각을 응답한다")
		void issuesImageUploads() throws Exception {
			UUID first = UUID.fromString("7f0c8a52-6f0b-4a43-9c39-0d6a1f5b2e11");
			UUID second = UUID.fromString("1c5de0c4-2a0e-4d43-8a5e-6f2b9d3c7a22");
			given(accommodationImageService.issueImageUploads(101L, List.of(new NewImageUpload("image/png", 348_160),
				new NewImageUpload("image/jpeg", 1_048_576)), MEMBER_ID))
				.willReturn(new ImageUploads(
					List.of(new ImageUpload(first, uploadUrl(first)), new ImageUpload(second, uploadUrl(second))),
					Instant.parse("2026-12-28T03:10:00Z")));

			issue(VALID_FILES)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.uploads[0].upload_id").value(is(first.toString())))
				.andExpect(jsonPath("$.data.uploads[0].upload_url").value(is(uploadUrl(first))))
				.andExpect(jsonPath("$.data.uploads[1].upload_id").value(is(second.toString())))
				.andExpect(jsonPath("$.data.expires_at").value(is("2026-12-28T03:10:00Z")))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					requestFields(
						fieldWithPath("files").description("올릴 파일 목록. 1개 이상, 숙소의 이미지는 기존 것과 합쳐 최대 30장"),
						fieldWithPath("files[].content_type").description("올릴 파일의 형식. image/jpeg 또는 image/png"),
						fieldWithPath("files[].size").description("올릴 파일의 크기(바이트). 1 이상, 최대 10MiB(10,485,760)")),
					successResponse(
						fieldWithPath("uploads[].upload_id").description("올린 뒤 확정할 때 보내는 업로드 ID. files와 같은 순서"),
						fieldWithPath("uploads[].upload_url").description("파일을 PUT으로 보낼 이미지 저장소의 주소"),
						fieldWithPath("expires_at").description("업로드 주소가 모두 만료되는 시각(UTC). 발급한 지 10분 뒤"))));
		}

		@ParameterizedTest(name = "{1}")
		@MethodSource("invalidFiles")
		@DisplayName("파일 목록이 없거나 비었거나 파일 정보가 빠지면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsMissingFileInfo(String body, String field) throws Exception {
			documentError(issue(body).andExpect(jsonPath("$.error.data[*].field").value(contains(field))),
				ErrorType.INVALID_INPUT_VALUE,
				"files가 없거나 비었거나, 파일의 content_type이나 size가 없거나 null");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 null이면 서비스 호출 없이 필드를 담지 않은 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(issue("null").andExpect(jsonPath("$.error.data").value(nullValue())),
				ErrorType.INVALID_INPUT_VALUE, "본문 null(error.data도 null)");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("파일이 100개를 넘으면 파일마다의 오류를 쌓지 않고 개수 오류 하나로 400(C001) 응답한다")
		void rejectsTooManyFilesWithoutValidatingItems() throws Exception {
			documentError(issue("{\"files\":[" + "{},".repeat(100) + "{}]}")
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("files")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("100개 이하여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "files가 100개 초과(파일은 검증하지 않고 error.data에 files 한 항목)");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("크기가 정수가 아니면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableSize() throws Exception {
			documentError(issue("{\"files\":[{\"content_type\":\"image/png\",\"size\":1.5}]}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("files[0].size"))),
				ErrorType.INVALID_TYPE_VALUE, "size가 정수가 아님. error.data에 그 필드");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(accommodationImageService)
				.issueImageUploads(eq(101L), anyList(), eq(MEMBER_ID));

			documentError(issue(VALID_FILES), errorType, situation);
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(
				mockMvc.perform(post(IMAGE_UPLOADS, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(VALID_FILES)),
				ErrorType.INVALID_TYPE_VALUE, "경로의 숙소 ID가 숫자가 아님");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		private ResultActions issue(String body) throws Exception {
			return mockMvc.perform(
				post(IMAGE_UPLOADS, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}

		private static String uploadUrl(UUID uploadId) {
			return "https://storage.example.com/uploads/accommodationInfos/101/" + uploadId
				+ "?X-Amz-Expires=600&X-Amz-Signature=example";
		}
	}

	@Nested
	@DisplayName("숙소 이미지 확정")
	class ConfirmAccommodationImagesTest {

		private static final UUID FIRST = UUID.fromString("7f0c8a52-6f0b-4a43-9c39-0d6a1f5b2e11");
		private static final UUID SECOND = UUID.fromString("1c5de0c4-2a0e-4d43-8a5e-6f2b9d3c7a22");
		private static final String VALID_CONFIRMATION = "{\"upload_ids\":[\"" + FIRST + "\",\"" + SECOND + "\"]}";

		static Stream<Arguments> invalidUploadIds() {
			return Stream.of(
				Arguments.of("{}", "upload_ids"),
				Arguments.of("{\"upload_ids\":[]}", "upload_ids"),
				Arguments.of("{\"upload_ids\":[null]}", "upload_ids[0]"),
				Arguments.of("{\"upload_ids\":[\"" + FIRST + "\",\"" + FIRST + "\"]}", "upload_ids"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(ErrorType.ACCOMMODATION_NOT_FOUND, "숙소가 없거나 삭제됐거나 다른 회원의 것"),
				Arguments.of(ErrorType.INVALID_IMAGE_FORMAT, "올라온 파일 중에 내용이 JPEG·PNG가 아닌 것이 있음"),
				Arguments.of(ErrorType.UPLOADED_IMAGE_NOT_FOUND,
					"올린 파일이 없거나, 만료돼 지워졌거나, 이미 확정했거나, 다른 숙소에서 발급했거나, 검사하는 사이에 바뀐 것이 있음"),
				Arguments.of(ErrorType.IMAGE_LIMIT_EXCEEDED, "이번 이미지까지 더하면 숙소의 이미지가 30장을 넘음"));
		}

		@Test
		@DisplayName("업로드 ID를 보낸 순서로 넘기고 201과 이번에 붙인 이미지를 Location 헤더 없이 응답한다")
		void confirmsImages() throws Exception {
			given(accommodationImageService.confirmImages(101L, List.of(FIRST, SECOND), MEMBER_ID))
				.willReturn(List.of(new StoredImage(301L, "https://cdn.example.com/accommodation-301.png"),
					new StoredImage(302L, "https://cdn.example.com/accommodation-302.jpg")));

			confirm(VALID_CONFIRMATION)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.uploaded_images[0].id").value(is(301)))
				.andExpect(jsonPath("$.data.uploaded_images[0].image_url")
					.value(is("https://cdn.example.com/accommodation-301.png")))
				.andExpect(jsonPath("$.data.uploaded_images[1].id").value(is(302)))
				.andExpect(header().doesNotExist("Location"))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					requestFields(fieldWithPath("upload_ids")
						.description("발급받아 파일을 올린 업로드 ID(UUID) 목록. 1개 이상, 같은 값은 한 번만, 보낸 순서대로 붙음")),
					successResponse(
						fieldWithPath("uploaded_images[].id").description("이번에 붙인 이미지 ID. 이미지 삭제 경로의 imageId에 사용"),
						fieldWithPath("uploaded_images[].image_url").description("이미지 주소. upload_ids와 같은 순서"))));
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("invalidUploadIds")
		@DisplayName("업로드 ID가 없거나 비었거나 같은 값이 두 번 있으면 서비스 호출 없이 400(C001)과 그 필드로 거절한다")
		void rejectsInvalidUploadIds(String body, String field) throws Exception {
			documentError(confirm(body).andExpect(jsonPath("$.error.data[*].field").value(contains(field))),
				ErrorType.INVALID_INPUT_VALUE, "upload_ids가 없거나 비었거나, null이나 같은 값이 두 번 있음");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("본문이 null이면 서비스 호출 없이 필드를 담지 않은 400(C001)으로 거절한다")
		void rejectsNullBody() throws Exception {
			documentError(confirm("null").andExpect(jsonPath("$.error.data").value(nullValue())),
				ErrorType.INVALID_INPUT_VALUE, "본문 null(error.data도 null)");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("업로드 ID가 100개를 넘으면 값마다의 오류를 쌓지 않고 개수 오류 하나로 400(C001) 응답한다")
		void rejectsTooManyUploadIdsWithoutValidatingItems() throws Exception {
			documentError(confirm("{\"upload_ids\":[" + "null,".repeat(100) + "null]}")
				.andExpect(jsonPath("$.error.data.length()").value(is(1)))
				.andExpect(jsonPath("$.error.data[0].field").value(is("upload_ids")))
				.andExpect(jsonPath("$.error.data[0].reason").value(is("100개 이하여야 합니다."))),
				ErrorType.INVALID_INPUT_VALUE, "upload_ids가 100개 초과(값은 검증하지 않고 error.data에 upload_ids 한 항목)");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("업로드 ID가 UUID가 아니면 서비스 호출 없이 400(C004)과 그 필드로 거절한다")
		void rejectsUnreadableUploadId() throws Exception {
			documentError(confirm("{\"upload_ids\":[\"room.png\"]}")
				.andExpect(jsonPath("$.error.data[0].field").value(is("upload_ids[0]"))),
				ErrorType.INVALID_TYPE_VALUE, "upload_ids에 UUID가 아닌 값이 있음. error.data에 그 필드");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(ErrorType errorType, String situation) throws Exception {
			willThrow(new CoreException(errorType)).given(accommodationImageService)
				.confirmImages(101L, List.of(FIRST, SECOND), MEMBER_ID);

			documentError(confirm(VALID_CONFIRMATION), errorType, situation);
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 서비스 호출 없이 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(
				mockMvc.perform(post(IMAGES, "abc").cookie(SESSION).contentType(MediaType.APPLICATION_JSON)
					.content(VALID_CONFIRMATION)),
				ErrorType.INVALID_TYPE_VALUE, "경로의 숙소 ID가 숫자가 아님");

			then(accommodationImageService).shouldHaveNoInteractions();
		}

		private ResultActions confirm(String body) throws Exception {
			return mockMvc
				.perform(post(IMAGES, 101).cookie(SESSION).contentType(MediaType.APPLICATION_JSON).content(body));
		}
	}

	@Nested
	@DisplayName("숙소 이미지 삭제")
	class DeleteAccommodationImageTest {

		static Stream<Arguments> nonNumericIdPairs() {
			return Stream.of(Arguments.of("abc", "301"), Arguments.of("101", "abc"));
		}

		static Stream<Arguments> serviceErrors() {
			return Stream.of(
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND), ErrorType.ACCOMMODATION_NOT_FOUND,
					"숙소가 없거나 삭제됐거나 다른 회원의 것"),
				Arguments.of(new CoreException(ErrorType.IMAGE_NOT_FOUND), ErrorType.IMAGE_NOT_FOUND,
					"이미지가 없거나 다른 호스트 숙소의 것"),
				Arguments.of(new CoreException(ErrorType.INVALID_INPUT), ErrorType.INVALID_INPUT, "이미지가 본인의 다른 숙소의 것"),
				Arguments.of(new CoreException(ErrorType.ACCOMMODATION_LAST_IMAGE_DELETION_DENIED),
					ErrorType.ACCOMMODATION_LAST_IMAGE_DELETION_DENIED, "게시 중인 숙소에 남은 마지막 이미지"));
		}

		@Test
		@DisplayName("본인 숙소의 이미지를 삭제하고 data를 null로 응답한다")
		void deletesImage() throws Exception {
			mockMvc.perform(delete(IMAGE, 101, 301).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data").value(nullValue()))
				.andDo(documentHandler(sessionCookie(),
					pathParameters(accommodationIdParameter(),
						parameterWithName("imageId")
							.description("삭제할 이미지 ID. 확정 응답의 uploaded_images[].id나 내 숙소 상세의 images[].id")),
					emptySuccessResponse()));

			then(accommodationImageService).should().deleteImage(101L, 301L, MEMBER_ID);
		}

		@ParameterizedTest(name = "{2}")
		@MethodSource("serviceErrors")
		@DisplayName("서비스가 거절한 이유를 상태와 코드로 응답한다")
		void writesServiceErrors(CoreException exception, ErrorType expected, String situation) throws Exception {
			willThrow(exception).given(accommodationImageService).deleteImage(101L, 301L, MEMBER_ID);

			documentError(mockMvc.perform(delete(IMAGE, 101, 301).cookie(SESSION)), expected, situation);
		}

		@ParameterizedTest(name = "{0}/{1}")
		@MethodSource("nonNumericIdPairs")
		@DisplayName("숙소 ID나 이미지 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericIds(String accommodationId, String imageId) throws Exception {
			documentError(mockMvc.perform(delete(IMAGE, accommodationId, imageId).cookie(SESSION)),
				ErrorType.INVALID_TYPE_VALUE, "경로의 숙소 ID나 이미지 ID가 숫자가 아님");

			then(accommodationImageService).shouldHaveNoInteractions();
		}
	}

	@Nested
	@DisplayName("내 숙소 목록 조회")
	class GetHostAccommodationsTest {

		@Test
		@DisplayName("본인 숙소를 최신순으로 응답하고 초안의 빈 값은 null로 응답한다")
		void returnsOwnAccommodations() throws Exception {
			LocalDateTime createdAt = LocalDateTime.parse("2027-01-01T03:00:00");
			LocalDateTime draftCreatedAt = LocalDateTime.parse("2026-12-31T09:00:00");
			String nextCursor = encodeCursor(100L, draftCreatedAt);
			given(accommodationQueryService.getMyAccommodations(eq(MEMBER_ID), any(), eq(null)))
				.willReturn(new HostAccommodationPage(List.of(
					new HostAccommodationProjection(101L, "서울 하우스", "https://cdn.example.com/accommodation-301.png",
						AccommodationStatus.PUBLISHED, "APARTMENT", "대한민국", "서울특별시", "서울", "종로구", createdAt),
					new HostAccommodationProjection(100L, null, null, AccommodationStatus.DRAFT, null, null, null, null,
						null, draftCreatedAt)),
					new CursorResponse.PageInfo(true, nextCursor, 2)));

			mockMvc.perform(get(HOST_ACCOMMODATIONS).cookie(SESSION).param("size", "2"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.accommodations[0].id").value(is(101)))
				.andExpect(jsonPath("$.data.accommodations[0].status").value(is("PUBLISHED")))
				.andExpect(jsonPath("$.data.accommodations[0].created_at").value(is("2027-01-01T03:00:00Z")))
				.andExpect(jsonPath("$.data.accommodations[1].name").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].thumbnail_url").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].type").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.country").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.state").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.city").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].address_summary.district").value(nullValue()))
				.andExpect(jsonPath("$.data.accommodations[1].created_at").value(is("2026-12-31T09:00:00Z")))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(is(nextCursor)))
				.andDo(documentHandler(sessionCookie(),
					queryParameters(parameterWithName("status").optional()
						.description(
							"숙소 상태 필터. DRAFT·PUBLISHED·UNPUBLISHED·DELETED(대소문자 구분, 앞뒤의 일반 공백은 무시), 생략하거나 빈 값이면 삭제되지 않은 모든 상태, DELETED는 빈 목록"))
						.and(cursorParameters()),
					successResponse(
						fieldWithPath("accommodations[].id").description("숙소 ID"),
						fieldWithPath("accommodations[].name").optional().type(JsonFieldType.STRING)
							.description("숙소 이름. 초안은 null일 수 있음"),
						fieldWithPath("accommodations[].thumbnail_url").optional().type(JsonFieldType.STRING)
							.description("대표 이미지 주소. 이미지가 없으면 null"),
						fieldWithPath("accommodations[].status").description("숙소 상태. DRAFT·PUBLISHED·UNPUBLISHED"),
						fieldWithPath("accommodations[].type").optional().type(JsonFieldType.STRING)
							.description("숙소 유형 코드. 초안은 null일 수 있음"),
						fieldWithPath("accommodations[].address_summary.country").optional().type(JsonFieldType.STRING)
							.description("국가. 주소가 없으면 null"),
						fieldWithPath("accommodations[].address_summary.state").optional().type(JsonFieldType.STRING)
							.description("시·도 또는 주"),
						fieldWithPath("accommodations[].address_summary.city").optional().type(JsonFieldType.STRING)
							.description("도시. 주소가 없으면 null"),
						fieldWithPath("accommodations[].address_summary.district").optional().type(JsonFieldType.STRING)
							.description("구·군"),
						fieldWithPath("accommodations[].created_at").optional().type(JsonFieldType.STRING)
							.description("UTC 생성 시각. 정렬 기준(같으면 ID 내림차순), 과거 데이터는 null"))
						.andWithPrefix("data.", pageInfoFields())));

			then(accommodationQueryService).should().getMyAccommodations(eq(MEMBER_ID),
				argThat(request -> request.size() == 2 && request.lastId() == null && request.lastCreatedAt() == null),
				eq(null));
		}

		@ParameterizedTest
		@EnumSource(AccommodationStatus.class)
		@DisplayName("status를 그대로 넘기고 cursor는 마지막 숙소 ID와 생성 시각으로 풀어 넘긴다")
		void passesStatusAndDecodedCursor(AccommodationStatus status) throws Exception {
			LocalDateTime lastCreatedAt = LocalDateTime.parse("2027-01-01T12:30:00");
			given(accommodationQueryService.getMyAccommodations(eq(MEMBER_ID), any(), eq(status)))
				.willReturn(new HostAccommodationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(HOST_ACCOMMODATIONS).cookie(SESSION).param("status", status.name())
				.param("cursor", encodeCursor(80L, lastCreatedAt)).param("size", "7"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.accommodations").isArray())
				.andExpect(jsonPath("$.data.accommodations").isEmpty());

			then(accommodationQueryService).should().getMyAccommodations(eq(MEMBER_ID),
				argThat(request -> request.size() == 7 && request.lastId() == 80L
					&& lastCreatedAt.equals(request.lastCreatedAt())),
				eq(status));
		}

		@Test
		@DisplayName("size를 생략하면 기본 크기로 넘긴다")
		void passesDefaultSize() throws Exception {
			given(accommodationQueryService.getMyAccommodations(eq(MEMBER_ID), any(), eq(null)))
				.willReturn(new HostAccommodationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(HOST_ACCOMMODATIONS).cookie(SESSION))
				.andExpect(status().isOk());

			then(accommodationQueryService).should().getMyAccommodations(eq(MEMBER_ID),
				argThat(request -> request.size() == CURSOR_DEFAULT_SIZE), eq(null));
		}

		@Test
		@DisplayName("과거 데이터라 생성 시각이 없는 숙소는 마지막 페이지에서 created_at을 null로 응답한다")
		void writesMissingCreatedAtAsNull() throws Exception {
			given(accommodationQueryService.getMyAccommodations(eq(MEMBER_ID), any(), eq(null)))
				.willReturn(new HostAccommodationPage(List.of(
					new HostAccommodationProjection(90L, "옛 숙소", null, AccommodationStatus.PUBLISHED, "APARTMENT",
						"대한민국",
						null, "서울", null, null)),
					new CursorResponse.PageInfo(false, null, 1)));

			mockMvc.perform(get(HOST_ACCOMMODATIONS).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.accommodations[0].created_at").value(nullValue()))
				.andExpect(jsonPath("$.data.page_info.has_next").value(is(false)))
				.andExpect(jsonPath("$.data.page_info.next_cursor").value(nullValue()));
		}

		static Stream<Arguments> lenientStatuses() {
			return Stream.of(Arguments.of("", null), Arguments.of(" DRAFT ", AccommodationStatus.DRAFT));
		}

		@ParameterizedTest(name = "\"{0}\"")
		@MethodSource("lenientStatuses")
		@DisplayName("빈 status는 생략과 같이 null로, 앞뒤에 일반 공백이 있는 status는 공백을 지워 넘긴다")
		void passesBlankStatusAsNullAndTrimsStatus(String status, AccommodationStatus expected) throws Exception {
			given(accommodationQueryService.getMyAccommodations(eq(MEMBER_ID), any(), eq(expected)))
				.willReturn(new HostAccommodationPage(List.of(), new CursorResponse.PageInfo(false, null, 0)));

			mockMvc.perform(get(HOST_ACCOMMODATIONS).cookie(SESSION).param("status", status))
				.andExpect(status().isOk());

			then(accommodationQueryService).should().getMyAccommodations(eq(MEMBER_ID), any(), eq(expected));
		}

		@ParameterizedTest
		@ValueSource(strings = {"UNKNOWN", "draft"})
		@DisplayName("status가 숙소 상태 이름으로 변환되지 않으면 400(C004)으로 거절한다")
		void rejectsUnknownStatus(String status) throws Exception {
			documentError(mockMvc.perform(get(HOST_ACCOMMODATIONS).cookie(SESSION).param("status", status)),
				ErrorType.INVALID_TYPE_VALUE, "status가 DRAFT·PUBLISHED·UNPUBLISHED·DELETED 중 하나로 변환되지 않음(대소문자 구분)");

			then(accommodationQueryService).shouldHaveNoInteractions();
		}

		private String encodeCursor(long lastId, LocalDateTime lastCreatedAt) {
			return new CursorEncoder(objectMapper).encode(new CursorData(lastId, lastCreatedAt));
		}
	}

	@Nested
	@DisplayName("내 숙소 상세 조회")
	class GetHostAccommodationDetailTest {

		@Test
		@DisplayName("본인 숙소의 관리용 상세를 전체 주소와 함께 응답한다")
		void returnsHostDetail() throws Exception {
			given(accommodationQueryService.getHostAccommodationDetail(101L, MEMBER_ID))
				.willReturn(new HostAccommodationDetail(
					new HostAccommodationDetailProjection(101L, "서울 하우스", "대중교통으로 이동하기 편리한 숙소입니다.", "APARTMENT",
						100000L, "KRW", LocalTime.of(15, 0), LocalTime.of(11, 0), "Asia/Seoul",
						AccommodationStatus.PUBLISHED,
						"대한민국", "서울특별시", "서울", "종로구", "가상로 123", "101호", "03000", 4, 1, 0),
					List.of(new AccommodationDetailSnapshot.Amenity("WIFI", 1)),
					List.of(new StoredImage(301L, "https://cdn.example.com/accommodation-301.png"))));

			mockMvc.perform(get(HOST_ACCOMMODATION, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.result").value(is("SUCCESS")))
				.andExpect(jsonPath("$.data.id").value(is(101)))
				.andExpect(jsonPath("$.data.check_out_time").value(is("11:00:00")))
				.andExpect(jsonPath("$.data.status").value(is("PUBLISHED")))
				.andExpect(jsonPath("$.data.address.street").value(is("가상로 123")))
				.andExpect(jsonPath("$.data.address.postal_code").value(is("03000")))
				.andExpect(jsonPath("$.data.policy.max_occupancy").value(is(4)))
				.andExpect(jsonPath("$.data.amenities[0].type").value(is("WIFI")))
				.andExpect(jsonPath("$.data.images[0].id").value(is(301)))
				.andExpect(
					jsonPath("$.data.images[0].image_url").value(is("https://cdn.example.com/accommodation-301.png")))
				.andDo(documentHandler(sessionCookie(), pathParameters(accommodationIdParameter()),
					successResponse(
						fieldWithPath("id").description("숙소 ID"),
						fieldWithPath("name").optional().type(JsonFieldType.STRING)
							.description("숙소 이름. 초안은 null일 수 있음"),
						fieldWithPath("description").optional().type(JsonFieldType.STRING).description("숙소 설명"),
						fieldWithPath("type").optional().type(JsonFieldType.STRING).description("숙소 유형 코드"),
						fieldWithPath("base_price").optional().type(JsonFieldType.NUMBER).description("1박 기본 요금(원)"),
						fieldWithPath("currency").description("통화. KRW"),
						fieldWithPath("check_in_time").optional().type(JsonFieldType.STRING)
							.description("숙소 현지 체크인 시간(HH:mm:ss). 초안 기본값 15:00:00"),
						fieldWithPath("check_out_time").optional().type(JsonFieldType.STRING)
							.description("숙소 현지 체크아웃 시간(HH:mm:ss). 초안 기본값 11:00:00"),
						fieldWithPath("time_zone_id").optional().type(JsonFieldType.STRING)
							.description("주소에서 계산한 IANA 시간대. 주소가 없으면 null"),
						fieldWithPath("status").description("숙소 상태. DRAFT·PUBLISHED·UNPUBLISHED"),
						fieldWithPath("address.country").optional().type(JsonFieldType.STRING).description("국가"),
						fieldWithPath("address.state").optional().type(JsonFieldType.STRING).description("시·도 또는 주"),
						fieldWithPath("address.city").optional().type(JsonFieldType.STRING).description("도시"),
						fieldWithPath("address.district").optional().type(JsonFieldType.STRING).description("구·군"),
						fieldWithPath("address.street").optional().type(JsonFieldType.STRING).description("도로명 주소"),
						fieldWithPath("address.detail").optional().type(JsonFieldType.STRING).description("상세 주소"),
						fieldWithPath("address.postal_code").optional().type(JsonFieldType.STRING).description("우편번호"),
						fieldWithPath("policy.max_occupancy").optional().type(JsonFieldType.NUMBER)
							.description("최대 수용 인원"),
						fieldWithPath("policy.infant_occupancy").optional().type(JsonFieldType.NUMBER)
							.description("유아 수용 인원"),
						fieldWithPath("policy.pet_occupancy").optional().type(JsonFieldType.NUMBER)
							.description("반려동물 수용 수"),
						fieldWithPath("amenities[].type")
							.description("편의시설 코드. 수정 요청 amenity_infos[].name에 쓰는 AMENITY_TYPE 공통 코드"),
						fieldWithPath("amenities[].count").description("편의시설 개수"),
						fieldWithPath("images[].id").description("이미지 ID. 오름차순, 이미지 삭제 경로의 imageId에 사용"),
						fieldWithPath("images[].image_url").description("이미지 주소"))));
		}

		@Test
		@DisplayName("주소·인원 정책이 없는 초안은 객체 안의 값을 null로, 편의시설·이미지는 빈 배열로 응답한다")
		void writesDraftValuesAsNull() throws Exception {
			given(accommodationQueryService.getHostAccommodationDetail(101L, MEMBER_ID))
				.willReturn(new HostAccommodationDetail(
					new HostAccommodationDetailProjection(101L, null, null, null, null, "KRW", null, null, null,
						AccommodationStatus.DRAFT, null, null, null, null, null, null, null, null, null, null),
					List.of(), List.of()));

			mockMvc.perform(get(HOST_ACCOMMODATION, 101).cookie(SESSION))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.name").value(nullValue()))
				.andExpect(jsonPath("$.data.description").value(nullValue()))
				.andExpect(jsonPath("$.data.type").value(nullValue()))
				.andExpect(jsonPath("$.data.base_price").value(nullValue()))
				.andExpect(jsonPath("$.data.currency").value(is("KRW")))
				.andExpect(jsonPath("$.data.check_in_time").value(nullValue()))
				.andExpect(jsonPath("$.data.check_out_time").value(nullValue()))
				.andExpect(jsonPath("$.data.time_zone_id").value(nullValue()))
				.andExpect(jsonPath("$.data.status").value(is("DRAFT")))
				.andExpect(jsonPath("$.data.address.country").value(nullValue()))
				.andExpect(jsonPath("$.data.address.state").value(nullValue()))
				.andExpect(jsonPath("$.data.address.city").value(nullValue()))
				.andExpect(jsonPath("$.data.address.district").value(nullValue()))
				.andExpect(jsonPath("$.data.address.street").value(nullValue()))
				.andExpect(jsonPath("$.data.address.detail").value(nullValue()))
				.andExpect(jsonPath("$.data.address.postal_code").value(nullValue()))
				.andExpect(jsonPath("$.data.policy.max_occupancy").value(nullValue()))
				.andExpect(jsonPath("$.data.policy.infant_occupancy").value(nullValue()))
				.andExpect(jsonPath("$.data.policy.pet_occupancy").value(nullValue()))
				.andExpect(jsonPath("$.data.amenities").isArray())
				.andExpect(jsonPath("$.data.amenities").isEmpty())
				.andExpect(jsonPath("$.data.images").isArray())
				.andExpect(jsonPath("$.data.images").isEmpty());
		}

		@Test
		@DisplayName("숙소 ID가 숫자가 아니면 400(C004)으로 거절한다")
		void rejectsNonNumericId() throws Exception {
			documentError(mockMvc.perform(get(HOST_ACCOMMODATION, "abc").cookie(SESSION)), ErrorType.INVALID_TYPE_VALUE,
				"경로의 숙소 ID가 숫자가 아님");

			then(accommodationQueryService).shouldHaveNoInteractions();
		}

		@Test
		@DisplayName("없거나 삭제됐거나 다른 회원의 숙소면 404(A001)로 응답한다")
		void rejectsUnavailableAccommodation() throws Exception {
			willThrow(new CoreException(ErrorType.ACCOMMODATION_NOT_FOUND)).given(accommodationQueryService)
				.getHostAccommodationDetail(101L, MEMBER_ID);

			documentError(mockMvc.perform(get(HOST_ACCOMMODATION, 101).cookie(SESSION)),
				ErrorType.ACCOMMODATION_NOT_FOUND, "숙소가 없거나 삭제됐거나 다른 회원의 것");
		}
	}
}
