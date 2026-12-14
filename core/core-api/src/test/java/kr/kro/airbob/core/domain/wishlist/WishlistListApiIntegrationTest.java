package kr.kro.airbob.core.domain.wishlist;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import tools.jackson.databind.JsonNode;

@DisplayName("위시리스트 목록 API 명세 시나리오(HTTP·MySQL)")
class WishlistListApiIntegrationTest extends WishlistApiScenarioSupport {

	private static final String NAME_MISSING = "필수 입력 항목입니다.";
	private static final String NAME_BLANK = "공백일 수 없습니다.";
	private static final String NAME_TOO_LONG = "255자 이하여야 합니다.";

	@Nested
	@DisplayName("공통 요청 처리")
	class CommonRequestTest {

		@ParameterizedTest
		@ValueSource(strings = {"member_id", "memberId"})
		@DisplayName("본문에 넣은 회원 ID 필드는 등록되지 않은 필드로 400(C001)과 보낸 키로 거절하고 목록을 만들지 않는다")
		void rejectsMemberIdInBody(String key) {
			Response response = post(OWNER, WISHLISTS, Map.of("name", "여행", key, OTHER));

			assertThat(response.status()).isEqualTo(400);
			assertThat(response.code()).isEqualTo("C001");
			assertThat(response.body().at("/error/data/0/field").asString()).isEqualTo(key);
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist", Integer.class)).isZero();
		}

		@Test
		@DisplayName("쿼리에 넣은 회원 ID는 등록되지 않은 쿼리 이름이라 400(C001)과 그 이름으로 거절한다")
		void rejectsMemberIdQuery() {
			post(OWNER, WISHLISTS, Map.of("name", "여행")).successId();

			Response response = list(OWNER, "?memberId=" + OTHER);

			assertThat(response.status()).isEqualTo(400);
			assertThat(response.code()).isEqualTo("C001");
			assertThat(response.body().at("/error/data/0/field").asString()).isEqualTo("memberId");
		}

		@Test
		@DisplayName("64비트 정수 범위를 넘는 경로·쿼리 ID는 400(C004)으로 거절한다")
		void rejectsIdsBeyondLongRange() {
			String beyond = "9223372036854775808";

			assertThat(patch(OWNER, WISHLISTS + "/" + beyond, Map.of("name", "여행")).code()).isEqualTo("C004");
			assertThat(membership(OWNER, "?accommodationId=" + beyond).code()).isEqualTo("C004");
		}

		@Test
		@DisplayName("JSON이 아닌 본문은 415(C011)로 거절하고 목록을 만들지 않는다")
		void rejectsNonJsonBody() {
			Response response = call(OWNER,
				MockMvcRequestBuilders.post(WISHLISTS).contentType(MediaType.TEXT_PLAIN).content("여행"));

			assertThat(response.status()).isEqualTo(415);
			assertThat(response.code()).isEqualTo("C011");
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist", Integer.class)).isZero();
		}

		@ParameterizedTest
		@ValueSource(strings = {"{\"name\":", "{\"name\":\"다른 여행\"} {}", "{\"name\":\"다른 여행\",\"name\":\"여행\"}"})
		@DisplayName("읽을 수 없는 JSON(깨진 문법, 값 뒤의 내용, 같은 키)은 400(C001)과 null인 error.data로 거절하고 목록을 만들지 않는다")
		void rejectsUnreadableJson(String body) {
			createWishlist(OWNER, "여행");

			Response response = post(OWNER, WISHLISTS, body);

			assertThat(response.status()).isEqualTo(400);
			assertThat(response.code()).isEqualTo("C001");
			assertThat(response.body().at("/error/data").isNull()).isTrue();
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist", Integer.class)).isEqualTo(1);
		}

		@Test
		@DisplayName("숫자 자리의 문자열은 400(C004)과 그 필드로 거절하고 숙소를 저장하지 않는다")
		void rejectsUnreadableValueWithItsField() {
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = post(OWNER, WISHLISTS + "/" + wishlistId + "/accommodations",
				"{\"accommodation_id\":\"abc\"}");

			assertThat(response.status()).isEqualTo(400);
			assertThat(response.code()).isEqualTo("C004");
			assertThat(response.body().at("/error/data/0/field").asString()).isEqualTo("accommodation_id");
			assertThat(linkCount(wishlistId)).isZero();
		}

		@Test
		@DisplayName("필드 검증 실패는 field·reason만 담고 거절한 입력 값은 돌려주지 않는다")
		void reportsFieldErrorsWithoutEchoingInput() {
			String name = "가".repeat(255) + "끝";

			Response response = post(OWNER, WISHLISTS, Map.of("name", name));

			assertThat(response.code()).isEqualTo("C001");
			JsonNode error = response.body().at("/error/data/0");
			assertThat(error.get("field").asString()).isEqualTo("name");
			assertThat(error.propertyNames()).containsExactlyInAnyOrder("field", "reason");
			assertThat(response.body().toString()).doesNotContain(name);
		}

		@Test
		@DisplayName("성공과 실패 응답 모두 result·data·error 세 키를 가진다")
		void keepsThreeTopLevelKeys() {
			Response success = list(OWNER, "");
			Response failure = patch(OWNER, WISHLISTS + "/999", Map.of("name", "여행"));

			assertThat(success.body().propertyNames()).containsExactlyInAnyOrder("result", "data", "error");
			assertThat(success.body().get("error").isNull()).isTrue();
			assertThat(failure.body().propertyNames()).containsExactlyInAnyOrder("result", "data", "error");
			assertThat(failure.body().get("result").asString()).isEqualTo("ERROR");
			assertThat(failure.data().isNull()).isTrue();
		}

		@Test
		@DisplayName("명세에 없는 메서드는 405(C002)와 Allow 헤더로 응답한다")
		void rejectsUnsupportedMethod() {
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = call(OWNER, MockMvcRequestBuilders.put(WISHLISTS + "/" + wishlistId));

			assertThat(response.status()).isEqualTo(405);
			assertThat(response.code()).isEqualTo("C002");
			assertThat(response.allow()).isNotBlank();
		}

		@Test
		@DisplayName("관리자 역할이어도 다른 회원의 목록과 연결은 없는 자원과 같은 404로 바꾸거나 보지 못한다")
		void hidesOthersResourcesFromAdmin() {
			insertPublished(101);
			long wishlistId = createWishlist(OTHER, "다른 회원 목록");
			long linkId = add(OTHER, wishlistId, 101);

			assertThat(patch(ADMIN, WISHLISTS + "/" + wishlistId, Map.of("name", "관리자")).code()).isEqualTo("W001");
			assertThat(detail(ADMIN, wishlistId, "").code()).isEqualTo("W001");
			assertThat(changeMemo(ADMIN, linkId, "관리자 메모").code()).isEqualTo("W003");
			assertThat(summary(OTHER, wishlistId, "").get("name").asString()).isEqualTo("다른 회원 목록");
			assertThat(storedMemo(linkId)).isNull();
		}

		@Test
		@DisplayName("목록의 숙소 조회·추가는 목록 아래 경로, 메모 변경·삭제는 연결 경로를 쓴다")
		void separatesListAndLinkPaths() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");

			Response added = addRequest(OWNER, wishlistId, 101);
			long linkId = added.successId();

			assertThat(detailIds(OWNER, wishlistId)).containsExactly(linkId);
			assertThat(changeMemo(OWNER, linkId, "창가").status()).isEqualTo(200);
			assertThat(remove(OWNER, linkId).status()).isEqualTo(200);
			assertThat(linkCount(wishlistId)).isZero();
		}

		@Test
		@DisplayName("연결 경로에 목록 ID를 넣은 옛 숙소 추가·조회는 405(C002)이고 Allow에는 PATCH·DELETE만 있으며 연결을 만들지 않는다")
		void rejectsListIdOnLinkPath() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			String linkPath = WISHLISTS + "/accommodations/" + wishlistId;

			Response added = post(OWNER, linkPath, Map.of("accommodation_id", 101));
			Response read = get(OWNER, linkPath);

			for (Response response : List.of(added, read)) {
				assertThat(response.status()).isEqualTo(405);
				assertThat(response.code()).isEqualTo("C002");
				assertThat(response.allow().split(",\\s*")).containsExactlyInAnyOrder("PATCH", "DELETE");
			}
			assertThat(linkCount(wishlistId)).isZero();
		}
	}

	@Nested
	@DisplayName("목록 생성")
	class CreateTest {

		@Test
		@DisplayName("새 목록은 숙소 없이 목록 조회의 첫 항목에 나온다")
		void showsNewEmptyListFirst() {
			createWishlist(OWNER, "예전 목록");
			long created = createWishlist(OWNER, "새 목록");

			JsonNode first = list(OWNER, "").data().get("wishlists").get(0);

			assertThat(first.get("id").asLong()).isEqualTo(created);
			assertThat(first.get("wishlist_item_count").asLong()).isZero();
			assertThat(first.get("thumbnail_image_url").isNull()).isTrue();
		}

		@ParameterizedTest
		@ValueSource(strings = {"a", "가"})
		@DisplayName("255자 이름은 201이고 조회한 이름이 잘리지 않는다")
		void keepsLongestName(String letter) {
			String name = letter.repeat(255);

			Response response = post(OWNER, WISHLISTS, Map.of("name", name));

			assertThat(response.status()).isEqualTo(201);
			assertThat(summary(OWNER, response.successId(), "").get("name").asString()).isEqualTo(name);
		}

		@Test
		@DisplayName("전각 공백만 있는 이름은 400(C001)으로 거절한다")
		void rejectsIdeographicSpaceName() {
			Response response = post(OWNER, WISHLISTS, Map.of("name", "\u3000\u3000"));

			assertThat(response.code()).isEqualTo("C001");
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM wishlist", Integer.class)).isZero();
		}

		@ParameterizedTest
		@MethodSource("missingOrBlankNames")
		@DisplayName("이름이 빠지면 필수 입력 이유, 비었거나 255자 이하의 공백뿐이면 공백 이유 하나만 준다")
		void reportsOneReasonForMissingName(String body, String reason) {
			Response response = post(OWNER, WISHLISTS, body);

			assertThat(response.code()).isEqualTo("C001");
			assertThat(response.reasons()).containsExactly(reason);
		}

		static Stream<Arguments> missingOrBlankNames() {
			return Stream.of(
				Arguments.of("{}", NAME_MISSING),
				Arguments.of("{\"name\":null}", NAME_MISSING),
				Arguments.of("{\"name\":\"\"}", NAME_BLANK),
				Arguments.of("{\"name\":\"   \"}", NAME_BLANK));
		}

		@Test
		@DisplayName("이름 길이는 UTF-16 단위로 세어 이모지 128개(256 단위)는 255자 상한 이유 하나로 거절한다")
		void countsNameInUtf16Units() {
			Response response = post(OWNER, WISHLISTS, Map.of("name", "😀".repeat(128)));

			assertThat(response.code()).isEqualTo("C001");
			assertThat(response.reasons()).containsExactly(NAME_TOO_LONG);
		}

		@Test
		@DisplayName("연속으로 만든 목록은 모두 다른 ID를 받고 만든 순서의 역순으로 조회된다")
		void listsConsecutiveCreationsNewestFirst() {
			List<Long> created = new ArrayList<>();
			for (int index = 1; index <= 5; index++) {
				created.add(createWishlist(OWNER, "목록 " + index));
			}

			assertThat(created).doesNotHaveDuplicates();
			assertThat(ids(list(OWNER, "").data().get("wishlists"), "id"))
				.containsExactlyElementsOf(created.reversed());
		}

		@ParameterizedTest
		@ValueSource(strings = {"<b>&\"'", " 서울 "})
		@DisplayName("특수문자·HTML·앞뒤 공백이 든 이름은 바꾸지 않고 저장해 돌려준다")
		void storesNameAsGiven(String name) {
			long created = createWishlist(OWNER, name);

			assertThat(summary(OWNER, created, "").get("name").asString()).isEqualTo(name);
		}
	}

	@Nested
	@DisplayName("목록 이름 변경")
	class RenameTest {

		@ParameterizedTest
		@MethodSource("invalidNames")
		@DisplayName("이름 변경도 생성과 같은 검증·이유로 빈 이름·전각 공백·이모지 128개를 거절하고 이름을 그대로 둔다")
		void validatesRenameLikeCreate(String body, String reason) {
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = patch(OWNER, WISHLISTS + "/" + wishlistId, body);

			assertThat(response.code()).isEqualTo("C001");
			assertThat(response.reasons()).containsExactly(reason);
			assertThat(summary(OWNER, wishlistId, "").get("name").asString()).isEqualTo("여행");
		}

		static Stream<Arguments> invalidNames() {
			return Stream.of(
				Arguments.of("{\"name\":\"\"}", NAME_BLANK),
				Arguments.of("{\"name\":\"\u3000\"}", NAME_BLANK),
				Arguments.of("{\"name\":\"" + "😀".repeat(128) + "\"}", NAME_TOO_LONG));
		}

		@ParameterizedTest(name = "요청자 {0}")
		@ValueSource(longs = {OWNER, HOST, ADMIN})
		@DisplayName("다른 회원·호스트·관리자가 남의 목록 이름을 바꾸면 없는 목록과 같은 404(W001)이고 이름은 그대로다")
		void hidesOthersList(long requesterId) {
			long wishlistId = createWishlist(OTHER, "다른 회원 목록");

			Response response = patch(requesterId, WISHLISTS + "/" + wishlistId, Map.of("name", "바꿈"));

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W001");
			assertThat(summary(OTHER, wishlistId, "").get("name").asString()).isEqualTo("다른 회원 목록");
		}

		@Test
		@DisplayName("삭제한 본인 목록이면 404(W001)이다")
		void rejectsDeletedList() {
			long wishlistId = createWishlist(OWNER, "여행");
			delete(OWNER, WISHLISTS + "/" + wishlistId);

			Response response = patch(OWNER, WISHLISTS + "/" + wishlistId, Map.of("name", "바꿈"));

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W001");
		}

		@Test
		@DisplayName("다른 목록과 같은 이름이나 지금 이름으로 바꿔도 200이다")
		void allowsDuplicateAndSameName() {
			createWishlist(OWNER, "가");
			long wishlistId = createWishlist(OWNER, "나");

			assertThat(patch(OWNER, WISHLISTS + "/" + wishlistId, Map.of("name", "가")).status()).isEqualTo(200);
			assertThat(patch(OWNER, WISHLISTS + "/" + wishlistId, Map.of("name", "가")).status()).isEqualTo(200);
			assertThat(summary(OWNER, wishlistId, "").get("name").asString()).isEqualTo("가");
		}

		@ParameterizedTest
		@ValueSource(ints = {1, 255})
		@DisplayName("1자·255자 이름으로 바꾸면 200과 목록 ID를 주고 조회에 그 이름이 잘리지 않고 나온다")
		void renamesToBoundaryLengths(int length) {
			long wishlistId = createWishlist(OWNER, "여행");
			String name = "가".repeat(length);

			Response response = patch(OWNER, WISHLISTS + "/" + wishlistId, Map.of("name", name));

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.successId()).isEqualTo(wishlistId);
			assertThat(summary(OWNER, wishlistId, "").get("name").asString()).isEqualTo(name);
		}

		@Test
		@DisplayName("이름을 바꿔도 생성 시각·목록 순서·숙소 수·표지는 그대로다")
		void keepsOrderAndAggregatesOnRename() {
			insertPublished(101);
			insertPublished(102);
			long oldest = createWishlist(OWNER, "첫째");
			long middle = createWishlist(OWNER, "둘째");
			long newest = createWishlist(OWNER, "셋째");
			add(OWNER, middle, 101);
			add(OWNER, middle, 102);
			JsonNode before = summary(OWNER, middle, "");

			patch(OWNER, WISHLISTS + "/" + middle, Map.of("name", "바꾼 둘째"));

			JsonNode after = summary(OWNER, middle, "");
			assertThat(ids(list(OWNER, "").data().get("wishlists"), "id")).containsExactly(newest, middle, oldest);
			assertThat(after.get("created_at")).isEqualTo(before.get("created_at"));
			assertThat(after.get("wishlist_item_count")).isEqualTo(before.get("wishlist_item_count"));
			assertThat(after.get("thumbnail_image_url")).isEqualTo(before.get("thumbnail_image_url"));
		}
	}

	@Nested
	@DisplayName("목록 삭제")
	class DeleteTest {

		@Test
		@DisplayName("삭제한 목록은 목록 조회에서 빠지고, 연속으로 지우면 남은 목록이 하나씩 준다")
		void removesDeletedListsOneByOne() {
			List<Long> created = new ArrayList<>(List.of(createWishlist(OWNER, "1"), createWishlist(OWNER, "2"),
				createWishlist(OWNER, "3")));

			while (!created.isEmpty()) {
				long target = created.removeFirst();
				assertThat(delete(OWNER, WISHLISTS + "/" + target).status()).isEqualTo(200);
				assertThat(ids(list(OWNER, "").data().get("wishlists"), "id"))
					.containsExactlyInAnyOrderElementsOf(created);
			}
		}

		@Test
		@DisplayName("이미 지운 목록을 다시 지우면 404(W001)다")
		void rejectsDeletingDeletedList() {
			long wishlistId = createWishlist(OWNER, "여행");
			delete(OWNER, WISHLISTS + "/" + wishlistId);

			Response response = delete(OWNER, WISHLISTS + "/" + wishlistId);

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W001");
		}

		@ParameterizedTest(name = "요청자 {0}")
		@ValueSource(longs = {OWNER, HOST, ADMIN})
		@DisplayName("다른 회원·호스트·관리자가 남의 목록을 지우면 없는 목록과 같은 404(W001)이고 목록·연결·숙소 수는 그대로다")
		void hidesOthersList(long requesterId) {
			insertPublished(101);
			long wishlistId = createWishlist(OTHER, "다른 회원 목록");
			add(OTHER, wishlistId, 101);

			Response response = delete(requesterId, WISHLISTS + "/" + wishlistId);

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W001");
			assertThat(summary(OTHER, wishlistId, "").get("wishlist_item_count").asLong()).isEqualTo(1);
			assertThat(linkCount(wishlistId)).isEqualTo(1);
		}

		@Test
		@DisplayName("삭제한 목록에만 있던 숙소는 저장되지 않은 상태가 된다")
		void unsavesAccommodationOnlyInDeletedList() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);

			delete(OWNER, WISHLISTS + "/" + wishlistId);

			assertThat(membership(OWNER, "?accommodationId=101").data().get("is_in_any_wishlist").asBoolean())
				.isFalse();
			assertThat(isInWishlistAfterViewing(OWNER, 101)).isFalse();
		}

		@Test
		@DisplayName("목록을 지워도 같은 숙소를 담은 다른 목록의 연결·메모·숙소 수·표지와 저장 표시, 숙소 자체는 그대로다")
		void keepsOtherListsAndAccommodation() {
			insertPublished(101);
			long deleted = createWishlist(OWNER, "지울 목록");
			long kept = createWishlist(OWNER, "남길 목록");
			add(OWNER, deleted, 101);
			changeMemo(OWNER, add(OWNER, deleted, published102()), "지워질 메모");
			long keptLink = add(OWNER, kept, 101);
			changeMemo(OWNER, keptLink, "남는 메모");
			JsonNode before = summary(OWNER, kept, "");

			delete(OWNER, WISHLISTS + "/" + deleted);

			assertThat(linkCount(deleted)).isZero();
			assertThat(summary(OWNER, kept, "")).isEqualTo(before);
			assertThat(storedMemo(keptLink)).isEqualTo("남는 메모");
			assertThat(membership(OWNER, "?accommodationId=101").data().get("is_in_any_wishlist").asBoolean()).isTrue();
			assertThat(isInWishlistAfterViewing(OWNER, 101)).isTrue();
			assertThat(jdbc.queryForObject("SELECT status FROM accommodation WHERE id = 101", String.class))
				.isEqualTo("PUBLISHED");
		}

		private long published102() {
			insertPublished(102);
			return 102;
		}
	}

	@Nested
	@DisplayName("내 목록 조회")
	class ReadTest {

		@Test
		@DisplayName("size를 생략하면 20개씩 주고 next_cursor로 나머지를 이어 받는다")
		void pagesWithDefaultSize() {
			for (int index = 0; index < 21; index++) {
				createWishlist(OWNER, "목록 " + index);
			}

			JsonNode first = list(OWNER, "").data();
			JsonNode second = list(OWNER, "?cursor=" + first.at("/page_info/next_cursor").asString()).data();

			assertThat(first.get("wishlists")).hasSize(20);
			assertThat(first.at("/page_info/has_next").asBoolean()).isTrue();
			assertThat(first.at("/page_info/current_size").asInt()).isEqualTo(20);
			assertThat(second.get("wishlists")).hasSize(1);
			assertThat(second.at("/page_info/has_next").asBoolean()).isFalse();
			assertThat(second.at("/page_info/next_cursor").isNull()).isTrue();
			assertThat(second.at("/page_info/current_size").asInt()).isEqualTo(1);
		}

		@Test
		@DisplayName("size 1과 50은 그 개수만 준다")
		void honorsSizeBounds() {
			for (int index = 0; index < 51; index++) {
				createWishlist(OWNER, "목록 " + index);
			}

			JsonNode one = list(OWNER, "?size=1").data();
			JsonNode fifty = list(OWNER, "?size=50").data();

			assertThat(one.get("wishlists")).hasSize(1);
			assertThat(one.at("/page_info/has_next").asBoolean()).isTrue();
			assertThat(fifty.get("wishlists")).hasSize(50);
			assertThat(fifty.at("/page_info/has_next").asBoolean()).isTrue();
		}

		@Test
		@DisplayName("페이지 사이에 목록이 생성·삭제돼도 다음 페이지에 겹치거나 빠지는 항목이 없다")
		void keepsCursorStableAcrossChanges() {
			List<Long> created = new ArrayList<>();
			for (int index = 0; index < 25; index++) {
				created.add(createWishlist(OWNER, "목록 " + index));
			}
			JsonNode first = list(OWNER, "?size=20").data();

			createWishlist(OWNER, "새 목록");
			delete(OWNER, WISHLISTS + "/" + created.get(2));
			JsonNode second = list(OWNER, "?size=20&cursor=" + first.at("/page_info/next_cursor").asString()).data();

			assertThat(ids(second.get("wishlists"), "id"))
				.containsExactly(created.get(4), created.get(3), created.get(1), created.get(0));
		}

		@Test
		@DisplayName("저장한 뒤 게시가 중단된 숙소는 그 목록에 들어 있지 않은 것으로 표시한다")
		void treatsUnpublishedAsNotContained() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);

			changeStatus(101, "UNPUBLISHED");

			JsonNode item = summary(OWNER, wishlistId, "&accommodationId=101");
			assertThat(item.get("is_contained").asBoolean()).isFalse();
			assertThat(item.get("wishlist_accommodation_id").isNull()).isTrue();
		}

		@Test
		@DisplayName("숙소 수는 보이는(게시된) 숙소만 센다")
		void countsOnlyVisibleAccommodations() {
			insertPublished(101);
			insertPublished(102);
			insertPublished(103);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);
			add(OWNER, wishlistId, 102);
			add(OWNER, wishlistId, 103);

			changeStatus(103, "UNPUBLISHED");

			assertThat(summary(OWNER, wishlistId, "").get("wishlist_item_count").asLong()).isEqualTo(2);
		}

		@Test
		@DisplayName("대표 숙소가 게시 중단되면 보이는 숙소 중 사진이 있는 최신 숙소의 사진을 표지로 쓴다")
		void skipsUnpublishedRepresentative() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", "/p2.jpg");
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);
			add(OWNER, wishlistId, 102);

			changeStatus(102, "UNPUBLISHED");

			assertThat(summary(OWNER, wishlistId, "").get("thumbnail_image_url").asString()).isEqualTo("/p1.jpg");
		}

		@Test
		@DisplayName("최신 숙소에 사진이 없으면 사진이 있는 그다음 최신 숙소의 사진을 표지로 쓴다")
		void skipsRepresentativeWithoutPhoto() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", null);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);
			add(OWNER, wishlistId, 102);

			assertThat(summary(OWNER, wishlistId, "").get("thumbnail_image_url").asString()).isEqualTo("/p1.jpg");
		}

		@Test
		@DisplayName("보이는 숙소가 모두 사진이 없으면 표지는 null이다")
		void hasNoThumbnailWithoutPhotos() {
			insertAccommodation(101, "PUBLISHED", null);
			insertAccommodation(102, "PUBLISHED", null);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);
			add(OWNER, wishlistId, 102);

			assertThat(summary(OWNER, wishlistId, "").get("thumbnail_image_url").isNull()).isTrue();
		}

		@Test
		@DisplayName("저장한 숙소가 삭제되면 숫자·표지·저장 여부·상세에서 빠지지만 연결과 메모는 남는다")
		void hidesDeletedAccommodationButKeepsLink() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", "/p2.jpg");
			long wishlistId = createWishlist(OWNER, "여행");
			long deletedLink = add(OWNER, wishlistId, 101);
			long keptLink = add(OWNER, wishlistId, 102);
			changeMemo(OWNER, deletedLink, "창가");

			changeStatus(101, "DELETED");

			JsonNode item = summary(OWNER, wishlistId, "&accommodationId=101");
			assertThat(item.get("wishlist_item_count").asLong()).isEqualTo(1);
			assertThat(item.get("is_contained").asBoolean()).isFalse();
			assertThat(membership(OWNER, "?accommodationId=101").data().get("is_in_any_wishlist").asBoolean())
				.isFalse();
			assertThat(detailIds(OWNER, wishlistId)).containsExactly(keptLink);
			assertThat(changeMemo(OWNER, deletedLink, "바뀐 메모").status()).isEqualTo(200);
			assertThat(storedMemo(deletedLink)).isEqualTo("바뀐 메모");
		}
	}
}
