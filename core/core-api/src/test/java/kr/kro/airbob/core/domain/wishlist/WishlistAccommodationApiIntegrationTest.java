package kr.kro.airbob.core.domain.wishlist;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import kr.kro.airbob.core.domain.accommodation.port.AccommodationWishlistReader;
import kr.kro.airbob.core.domain.search.port.SearchWishlistReader;
import tools.jackson.databind.JsonNode;

@DisplayName("위시리스트 숙소 API 명세 시나리오(HTTP·MySQL)")
class WishlistAccommodationApiIntegrationTest extends WishlistApiScenarioSupport {

	@Autowired
	private AccommodationWishlistReader accommodationWishlistReader;
	@Autowired
	private SearchWishlistReader searchWishlistReader;

	private JsonNode state(long memberId, String query) {
		return membership(memberId, query).data();
	}

	@Nested
	@DisplayName("숙소 저장 여부 조회")
	class MembershipTest {

		@Test
		@DisplayName("공개 숙소가 지정한 목록에 있으면 세 값이 모두 true다")
		void reportsContainedPublishedAccommodation() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);

			JsonNode state = state(OWNER, "?accommodationId=101&wishlistId=" + wishlistId);

			assertThat(state.get("is_in_any_wishlist").asBoolean()).isTrue();
			assertThat(state.get("target_wishlist_found").asBoolean()).isTrue();
			assertThat(state.get("target_wishlist_contains").asBoolean()).isTrue();
		}

		@Test
		@DisplayName("wishlistId를 생략해도 공개 숙소의 전체 저장 여부는 계산한다")
		void computesAnyWithoutTarget() {
			insertPublished(101);
			add(OWNER, createWishlist(OWNER, "여행"), 101);

			JsonNode state = state(OWNER, "?accommodationId=101");

			assertThat(state.get("is_in_any_wishlist").asBoolean()).isTrue();
			assertThat(state.get("target_wishlist_found").asBoolean()).isFalse();
			assertThat(state.get("target_wishlist_contains").isNull()).isTrue();
		}

		@Test
		@DisplayName("내 다른 목록에 있으면 지정 목록이 남의 것·삭제됨·없음이어도 전체 여부는 true다")
		void computesAnyIndependentlyOfTarget() {
			insertPublished(101);
			add(OWNER, createWishlist(OWNER, "여행"), 101);
			long othersList = createWishlist(OTHER, "다른 회원 목록");
			long deletedList = createWishlist(OWNER, "지운 목록");
			delete(OWNER, WISHLISTS + "/" + deletedList);

			for (long target : List.of(othersList, deletedList, 999_999L)) {
				JsonNode state = state(OWNER, "?accommodationId=101&wishlistId=" + target);
				assertThat(state.get("is_in_any_wishlist").asBoolean()).isTrue();
				assertThat(state.get("target_wishlist_found").asBoolean()).isFalse();
				assertThat(state.get("target_wishlist_contains").isNull()).isTrue();
			}
		}

		@Test
		@DisplayName("저장한 뒤 게시가 중단된 숙소는 저장되지 않은 것으로 본다")
		void treatsUnpublishedAsNotSaved() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			add(OWNER, wishlistId, 101);

			changeStatus(101, "UNPUBLISHED");

			JsonNode state = state(OWNER, "?accommodationId=101&wishlistId=" + wishlistId);
			assertThat(state.get("is_in_any_wishlist").asBoolean()).isFalse();
			assertThat(state.get("target_wishlist_found").asBoolean()).isTrue();
			assertThat(state.get("target_wishlist_contains").asBoolean()).isFalse();
		}

		@Test
		@DisplayName("추가·게시 중단·재게시·목록 삭제·연결 삭제를 거치는 동안 저장 표시를 계산하는 모든 쿼리가 같은 답을 낸다")
		void keepsSavedFlagsConsistentAcrossQueries() {
			insertPublished(101);
			long first = createWishlist(OWNER, "여행");
			long second = createWishlist(OWNER, "출장");
			assertSavedIn(first, false);
			assertSavedAnywhere(false);

			add(OWNER, first, 101);
			long secondLink = add(OWNER, second, 101);
			assertSavedIn(first, true);
			assertSavedIn(second, true);
			assertSavedAnywhere(true);

			changeStatus(101, "UNPUBLISHED");
			assertSavedIn(first, false);
			assertSavedIn(second, false);
			assertSavedAnywhere(false);

			changeStatus(101, "PUBLISHED");
			assertSavedIn(first, true);
			assertSavedIn(second, true);
			assertSavedAnywhere(true);

			delete(OWNER, WISHLISTS + "/" + first);
			assertThat(state(OWNER, "?accommodationId=101&wishlistId=" + first).get("target_wishlist_found")
				.asBoolean()).isFalse();
			assertSavedIn(second, true);
			assertSavedAnywhere(true);

			remove(OWNER, secondLink);
			assertSavedIn(second, false);
			assertSavedAnywhere(false);
		}

		/** 목록 하나의 숙소 수·포함 여부·표지, 저장 여부 API의 지정 목록 값, 상세 항목과 숙소 101 저장 여부의 일치 단언 */
		private void assertSavedIn(long wishlistId, boolean saved) {
			JsonNode summary = summary(OWNER, wishlistId, "&accommodationId=101");
			assertThat(summary.get("wishlist_item_count").asLong()).isEqualTo(saved ? 1 : 0);
			assertThat(summary.get("is_contained").asBoolean()).isEqualTo(saved);
			assertThat(summary.get("thumbnail_image_url").isNull()).isEqualTo(!saved);
			assertThat(state(OWNER, "?accommodationId=101&wishlistId=" + wishlistId).get("target_wishlist_contains")
				.asBoolean()).isEqualTo(saved);
			assertThat(detailIds(OWNER, wishlistId)).hasSize(saved ? 1 : 0);
		}

		/** 저장 여부 API의 전체 값, 숙소 상세 포트, 검색·최근 본 숙소 일괄 포트와 숙소 101 저장 여부의 일치 단언 */
		private void assertSavedAnywhere(boolean saved) {
			assertThat(state(OWNER, "?accommodationId=101").get("is_in_any_wishlist").asBoolean()).isEqualTo(saved);
			assertThat(accommodationWishlistReader.isInWishlist(101L, OWNER)).isEqualTo(saved);
			assertThat(searchWishlistReader.readWishlistedAccommodationIds(OWNER, List.of(101L)).contains(101L))
				.isEqualTo(saved);
		}

		@Test
		@DisplayName("숙소 상세의 찜 표시도 게시가 중단된 숙소는 저장되지 않은 것으로 본다")
		void treatsUnpublishedAsNotSavedOnDetail() {
			insertPublished(101);
			add(OWNER, createWishlist(OWNER, "여행"), 101);
			assertThat(accommodationWishlistReader.isInWishlist(101L, OWNER)).isTrue();

			changeStatus(101, "UNPUBLISHED");

			assertThat(accommodationWishlistReader.isInWishlist(101L, OWNER)).isFalse();
		}

		@Test
		@DisplayName("최근 본 숙소 기록을 지워도 저장 여부는 그대로다")
		void keepsSavedAfterRecentlyViewedDeletion() {
			insertPublished(101);
			add(OWNER, createWishlist(OWNER, "여행"), 101);
			isInWishlistAfterViewing(OWNER, 101);

			delete(OWNER, "/api/v1/members/recently-viewed/101");

			assertThat(state(OWNER, "?accommodationId=101").get("is_in_any_wishlist").asBoolean()).isTrue();
		}
	}

	@Nested
	@DisplayName("목록에 숙소 추가")
	class AddTest {

		@Test
		@DisplayName("공개 숙소를 추가하면 201과 연결 ID를 주고, 그 ID는 목록·상세 조회와 같으며 처음 메모는 null이다")
		void addsWithCreatedStatus() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = addRequest(OWNER, wishlistId, 101);

			assertThat(response.status()).isEqualTo(201);
			long linkId = response.successId();
			assertThat(summary(OWNER, wishlistId, "&accommodationId=101").get("wishlist_accommodation_id").asLong())
				.isEqualTo(linkId);
			JsonNode item = detailItem(OWNER, wishlistId, linkId);
			assertThat(item.isMissingNode()).isFalse();
			assertThat(item.get("memo").isNull()).isTrue();
		}

		@Test
		@DisplayName("추가 직후 저장 여부와 최근 본 숙소 표시가 true가 된다")
		void marksSavedImmediately() {
			insertPublished(101);
			assertThat(isInWishlistAfterViewing(OWNER, 101)).isFalse();

			add(OWNER, createWishlist(OWNER, "여행"), 101);

			assertThat(state(OWNER, "?accommodationId=101").get("is_in_any_wishlist").asBoolean()).isTrue();
			assertThat(isInWishlistAfterViewing(OWNER, 101)).isTrue();
		}

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "UNPUBLISHED", "DELETED"})
		@DisplayName("게시되지 않은 숙소는 404(A001)이고 연결을 만들지 않는다")
		void rejectsUnpublishedAccommodation(String status) {
			insertAccommodation(101, status, "/p1.jpg");
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = addRequest(OWNER, wishlistId, 101);

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("A001");
			assertThat(linkCount(wishlistId)).isZero();
		}

		@Test
		@DisplayName("없는 숙소는 404(A001)이고 연결을 만들지 않는다")
		void rejectsMissingAccommodation() {
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = addRequest(OWNER, wishlistId, 999_999);

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("A001");
			assertThat(linkCount(wishlistId)).isZero();
		}

		@Test
		@DisplayName("없거나 삭제된 목록과 다른 회원의 목록은 모두 404(W001)이고 연결을 만들지 않는다")
		void rejectsUnavailableLists() {
			insertPublished(101);
			long deletedList = createWishlist(OWNER, "지운 목록");
			delete(OWNER, WISHLISTS + "/" + deletedList);
			long othersList = createWishlist(OTHER, "다른 회원 목록");

			assertThat(addRequest(OWNER, 999_999, 101).code()).isEqualTo("W001");
			assertThat(addRequest(OWNER, deletedList, 101).code()).isEqualTo("W001");
			assertThat(addRequest(OWNER, othersList, 101).code()).isEqualTo("W001");
			assertThat(linkCount(deletedList)).isZero();
			assertThat(linkCount(othersList)).isZero();
		}

		@ParameterizedTest(name = "요청자 {0}")
		@ValueSource(longs = {OWNER, HOST, ADMIN})
		@DisplayName("남의 목록이면 숙소가 비공개거나 이미 들어 있어도 다른 회원·호스트·관리자 모두 목록 검사에서 404(W001)이다")
		void hidesOthersListBeforeAccommodationChecks(long requesterId) {
			insertPublished(101);
			insertAccommodation(102, "UNPUBLISHED", "/u.jpg");
			long othersList = createWishlist(OTHER, "다른 회원 목록");
			add(OTHER, othersList, 101);

			for (long accommodationId : List.of(101L, 102L, 999_999L)) {
				Response response = addRequest(requesterId, othersList, accommodationId);
				assertThat(response.status()).isEqualTo(404);
				assertThat(response.code()).isEqualTo("W001");
			}
			assertThat(linkCount(othersList)).isEqualTo(1);
		}

		@Test
		@DisplayName("이미 있는 숙소를 다시 넣으면 409(W004)이고 기존 연결의 ID·메모·추가 시각, 숙소 수와 표지는 그대로다")
		void keepsExistingLinkOnDuplicate() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", "/p2.jpg");
			long wishlistId = createWishlist(OWNER, "여행");
			long linkId = add(OWNER, wishlistId, 101);
			changeMemo(OWNER, linkId, "창가");
			add(OWNER, wishlistId, 102);
			JsonNode before = detailItem(OWNER, wishlistId, linkId);
			JsonNode summaryBefore = summary(OWNER, wishlistId, "");

			Response response = addRequest(OWNER, wishlistId, 101);

			assertThat(response.status()).isEqualTo(409);
			assertThat(response.code()).isEqualTo("W004");
			assertThat(detailItem(OWNER, wishlistId, linkId)).isEqualTo(before);
			assertThat(summary(OWNER, wishlistId, "")).isEqualTo(summaryBefore);
		}

		@Test
		@DisplayName("같은 숙소를 다른 목록에도 저장할 수 있다")
		void savesSameAccommodationInAnotherList() {
			insertPublished(101);
			long first = add(OWNER, createWishlist(OWNER, "첫째"), 101);

			Response response = addRequest(OWNER, createWishlist(OWNER, "둘째"), 101);

			assertThat(response.status()).isEqualTo(201);
			assertThat(response.successId()).isNotEqualTo(first);
		}

		@Test
		@DisplayName("삭제한 숙소를 다시 추가하면 새 연결이 생기고 이전 메모는 돌아오지 않으며, 옛 연결 ID는 404(W003)이다")
		void readdsWithNewLink() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", "/p2.jpg");
			long wishlistId = createWishlist(OWNER, "여행");
			long oldLink = add(OWNER, wishlistId, 101);
			changeMemo(OWNER, oldLink, "옛 메모");
			add(OWNER, wishlistId, 102);
			remove(OWNER, oldLink);

			Response response = addRequest(OWNER, wishlistId, 101);

			assertThat(response.status()).isEqualTo(201);
			long newLink = response.successId();
			assertThat(newLink).isNotEqualTo(oldLink);
			assertThat(storedMemo(newLink)).isNull();
			assertThat(summary(OWNER, wishlistId, "").get("thumbnail_image_url").asString()).isEqualTo("/p1.jpg");
			changeMemo(OWNER, newLink, "새 메모");
			assertThat(changeMemo(OWNER, oldLink, "늦은 요청").code()).isEqualTo("W003");
			assertThat(remove(OWNER, oldLink).code()).isEqualTo("W003");
			assertThat(storedMemo(newLink)).isEqualTo("새 메모");
		}

		@Test
		@DisplayName("accommodation_id가 64비트 정수 범위를 넘으면 잘라 받지 않고 400(C004)과 accommodation_id 항목으로 거절한다")
		void rejectsAccommodationIdBeyondLongRange() {
			long wishlistId = createWishlist(OWNER, "여행");

			Response response = post(OWNER, WISHLISTS + "/" + wishlistId + "/accommodations",
				"{\"accommodation_id\":9223372036854775808}");

			assertThat(response.status()).isEqualTo(400);
			assertThat(response.code()).isEqualTo("C004");
			assertThat(response.body().at("/error/data/0/field").asString()).isEqualTo("accommodation_id");
			assertThat(linkCount(wishlistId)).isZero();
		}

		@Test
		@DisplayName("저장한 숙소가 게시 중단된 뒤 다시 추가하면 404(A001)이고 기존 연결과 메모는 그대로다")
		void keepsHiddenLinkOnReadd() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			long linkId = add(OWNER, wishlistId, 101);
			changeMemo(OWNER, linkId, "창가");
			changeStatus(101, "UNPUBLISHED");

			Response response = addRequest(OWNER, wishlistId, 101);

			assertThat(response.code()).isEqualTo("A001");
			assertThat(linkCount(wishlistId)).isEqualTo(1);
			assertThat(storedMemo(linkId)).isEqualTo("창가");
		}

		@Test
		@DisplayName("호스트도 자기 공개 숙소를 저장할 수 있다")
		void allowsHostToSaveOwnAccommodation() {
			insertPublished(101);

			Response response = addRequest(HOST, createWishlist(HOST, "내 숙소"), 101);

			assertThat(response.status()).isEqualTo(201);
		}

		@Test
		@DisplayName("숙소를 추가해도 숙소의 상태와 수정 시각은 바뀌지 않는다")
		void leavesAccommodationUntouched() {
			insertPublished(101);
			Map<String, Object> before = jdbc
				.queryForMap("SELECT status, updated_at FROM accommodation WHERE id = 101");

			add(OWNER, createWishlist(OWNER, "여행"), 101);

			assertThat(jdbc.queryForMap("SELECT status, updated_at FROM accommodation WHERE id = 101"))
				.isEqualTo(before);
		}
	}

	@Nested
	@DisplayName("저장한 숙소 메모 변경")
	class MemoTest {

		private long wishlistId;
		private long linkId;

		private void saveLink() {
			insertPublished(101);
			wishlistId = createWishlist(OWNER, "여행");
			linkId = add(OWNER, wishlistId, 101);
		}

		@ParameterizedTest
		@ValueSource(strings = {"가", " 역 근처 ", "<script>&\"'\n🏠"})
		@DisplayName("메모를 바꾸면 200과 연결 ID를 주고 상세 조회에 받은 값 그대로 나온다")
		void storesMemoAsGiven(String memo) {
			saveLink();

			Response response = changeMemo(OWNER, linkId, memo);

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.successId()).isEqualTo(linkId);
			assertThat(detailItem(OWNER, wishlistId, linkId).get("memo").asString()).isEqualTo(memo);
		}

		@Test
		@DisplayName("1,024자 메모와 이모지 512개(1,024 단위) 메모는 받고, 이모지 513개는 400(C001)이다")
		void countsMemoInUtf16Units() {
			saveLink();

			assertThat(changeMemo(OWNER, linkId, "a".repeat(1024)).status()).isEqualTo(200);
			assertThat(detailItem(OWNER, wishlistId, linkId).get("memo").asString()).isEqualTo("a".repeat(1024));
			assertThat(changeMemo(OWNER, linkId, "😀".repeat(512)).status()).isEqualTo(200);
			assertThat(changeMemo(OWNER, linkId, "😀".repeat(513)).code()).isEqualTo("C001");
			assertThat(storedMemo(linkId)).isEqualTo("😀".repeat(512));
		}

		@ParameterizedTest
		@ValueSource(strings = {"", "   "})
		@DisplayName("빈 문자열이나 공백만 있는 메모는 메모를 지운다")
		void clearsMemoWithBlankText(String memo) {
			saveLink();
			changeMemo(OWNER, linkId, "창가");

			Response response = changeMemo(OWNER, linkId, memo);

			assertThat(response.status()).isEqualTo(200);
			assertThat(detailItem(OWNER, wishlistId, linkId).get("memo").isNull()).isTrue();
		}

		@Test
		@DisplayName("null 메모와 memo가 빠진 본문은 400(C001)이고 메모는 그대로다")
		void rejectsNullMemo() {
			saveLink();
			changeMemo(OWNER, linkId, "창가");

			String uri = WISHLISTS + "/accommodations/" + linkId;
			assertThat(patch(OWNER, uri, "{\"memo\":null}").code()).isEqualTo("C001");
			assertThat(patch(OWNER, uri, "{}").code()).isEqualTo("C001");
			assertThat(storedMemo(linkId)).isEqualTo("창가");
		}

		@ParameterizedTest(name = "요청자 {0}")
		@ValueSource(longs = {OWNER, HOST, ADMIN})
		@DisplayName("다른 회원·호스트·관리자가 남의 연결 메모를 바꾸면 없는 연결과 같은 404(W003)이고 메모는 그대로다")
		void hidesOthersLink(long requesterId) {
			insertPublished(101);
			long othersLink = add(OTHER, createWishlist(OTHER, "다른 회원 목록"), 101);
			changeMemo(OTHER, othersLink, "남의 메모");

			Response response = changeMemo(requesterId, othersLink, "바꿈");

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W003");
			assertThat(storedMemo(othersLink)).isEqualTo("남의 메모");
		}

		@Test
		@DisplayName("없는 연결, 지운 연결, 삭제된 목록에 있던 연결이면 404(W003)이다")
		void reportsMissingLinks() {
			saveLink();
			long removed = add(OWNER, wishlistId, published102());
			remove(OWNER, removed);
			long deletedList = createWishlist(OWNER, "지울 목록");
			long orphan = add(OWNER, deletedList, 101);
			delete(OWNER, WISHLISTS + "/" + deletedList);

			for (long target : List.of(999_999L, removed, orphan)) {
				Response response = changeMemo(OWNER, target, "바꿈");
				assertThat(response.status()).isEqualTo(404);
				assertThat(response.code()).isEqualTo("W003");
			}
		}

		@Test
		@DisplayName("게시가 중단된 숙소의 연결도 메모를 바꿀 수 있다")
		void changesMemoOfHiddenAccommodation() {
			saveLink();
			changeStatus(101, "UNPUBLISHED");

			assertThat(changeMemo(OWNER, linkId, "숨은 숙소 메모").status()).isEqualTo(200);
			assertThat(storedMemo(linkId)).isEqualTo("숨은 숙소 메모");
		}

		@Test
		@DisplayName("메모를 바꿔도 추가 시각·상세 순서·숙소 수·표지는 그대로이고 같은 메모로 두 번 바꿔도 200이다")
		void keepsOrderAndAggregatesOnMemoChange() {
			saveLink();
			long newer = add(OWNER, wishlistId, published102());
			JsonNode item = detailItem(OWNER, wishlistId, linkId);
			JsonNode summary = summary(OWNER, wishlistId, "");

			assertThat(changeMemo(OWNER, linkId, "창가").status()).isEqualTo(200);
			assertThat(changeMemo(OWNER, linkId, "창가").status()).isEqualTo(200);

			assertThat(detailIds(OWNER, wishlistId)).containsExactly(newer, linkId);
			assertThat(detailItem(OWNER, wishlistId, linkId).get("created_at")).isEqualTo(item.get("created_at"));
			assertThat(summary(OWNER, wishlistId, "")).isEqualTo(summary);
		}

		@Test
		@DisplayName("메모는 목록별·회원별로 따로다")
		void keepsMemosPerLink() {
			saveLink();
			long secondList = add(OWNER, createWishlist(OWNER, "둘째"), 101);
			long othersLink = add(OTHER, createWishlist(OTHER, "다른 회원"), 101);

			changeMemo(OWNER, linkId, "첫째 메모");

			assertThat(storedMemo(secondList)).isNull();
			assertThat(storedMemo(othersLink)).isNull();
		}

		private long published102() {
			insertPublished(102);
			return 102;
		}
	}

	@Nested
	@DisplayName("목록에서 숙소 삭제")
	class RemoveTest {

		@Test
		@DisplayName("본인 연결을 지우면 200과 빈 데이터를 주고 숙소 수가 줄며 상세 조회에서 빠진다")
		void removesOwnLink() {
			insertPublished(101);
			insertPublished(102);
			long wishlistId = createWishlist(OWNER, "여행");
			long removed = add(OWNER, wishlistId, 101);
			long kept = add(OWNER, wishlistId, 102);

			Response response = remove(OWNER, removed);

			assertThat(response.status()).isEqualTo(200);
			assertThat(response.data().isNull()).isTrue();
			assertThat(summary(OWNER, wishlistId, "").get("wishlist_item_count").asLong()).isEqualTo(1);
			assertThat(detailIds(OWNER, wishlistId)).containsExactly(kept);
		}

		@ParameterizedTest(name = "요청자 {0}")
		@ValueSource(longs = {OWNER, HOST, ADMIN})
		@DisplayName("다른 회원·호스트·관리자가 남의 연결을 지우면 없는 연결과 같은 404(W003)이고 연결은 그대로다")
		void hidesOthersLink(long requesterId) {
			insertPublished(101);
			long othersList = createWishlist(OTHER, "다른 회원 목록");
			long othersLink = add(OTHER, othersList, 101);

			Response response = remove(requesterId, othersLink);

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W003");
			assertThat(linkCount(othersList)).isEqualTo(1);
		}

		@Test
		@DisplayName("없는 연결, 두 번째 삭제, 삭제된 목록에 있던 연결이면 404(W003)이다")
		void reportsMissingLinks() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			long removed = add(OWNER, wishlistId, 101);
			assertThat(remove(OWNER, removed).status()).isEqualTo(200);
			long deletedList = createWishlist(OWNER, "지울 목록");
			long orphan = add(OWNER, deletedList, 101);
			delete(OWNER, WISHLISTS + "/" + deletedList);

			for (long target : List.of(999_999L, removed, orphan)) {
				Response response = remove(OWNER, target);
				assertThat(response.status()).isEqualTo(404);
				assertThat(response.code()).isEqualTo("W003");
			}
		}

		@Test
		@DisplayName("대표를 지우면 남은 숙소 중 추가 시각이 같으면 연결 ID가 큰 숙소의 사진이 표지가 된다")
		void picksNextRepresentativeByTimeThenId() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", "/p2.jpg");
			insertAccommodation(103, "PUBLISHED", "/p3.jpg");
			long wishlistId = createWishlist(OWNER, "여행");
			long first = add(OWNER, wishlistId, 101);
			long second = add(OWNER, wishlistId, 102);
			long representative = add(OWNER, wishlistId, 103);
			jdbc.update("UPDATE wishlist_accommodation SET created_at = '2026-07-01 00:00:00' WHERE id IN (?, ?)",
				first, second);

			remove(OWNER, representative);

			assertThat(summary(OWNER, wishlistId, "").get("thumbnail_image_url").asString()).isEqualTo("/p2.jpg");
		}

		@Test
		@DisplayName("대표가 아닌 숙소를 지우면 표지는 그대로이고 숙소 수만 준다")
		void keepsThumbnailWhenRemovingOlderAccommodation() {
			insertAccommodation(101, "PUBLISHED", "/p1.jpg");
			insertAccommodation(102, "PUBLISHED", "/p2.jpg");
			long wishlistId = createWishlist(OWNER, "여행");
			long older = add(OWNER, wishlistId, 101);
			add(OWNER, wishlistId, 102);

			remove(OWNER, older);

			JsonNode summary = summary(OWNER, wishlistId, "");
			assertThat(summary.get("thumbnail_image_url").asString()).isEqualTo("/p2.jpg");
			assertThat(summary.get("wishlist_item_count").asLong()).isEqualTo(1);
		}

		@Test
		@DisplayName("한 목록의 연결을 지워도 다른 목록의 같은 숙소 연결·메모·숙소 수·표지와 저장 표시는 그대로다")
		void keepsSameAccommodationInOtherList() {
			insertPublished(101);
			long first = createWishlist(OWNER, "첫째");
			long second = createWishlist(OWNER, "둘째");
			long removed = add(OWNER, first, 101);
			long kept = add(OWNER, second, 101);
			changeMemo(OWNER, kept, "남는 메모");
			JsonNode before = summary(OWNER, second, "");

			remove(OWNER, removed);

			assertThat(summary(OWNER, second, "")).isEqualTo(before);
			assertThat(storedMemo(kept)).isEqualTo("남는 메모");
			assertThat(state(OWNER, "?accommodationId=101").get("is_in_any_wishlist").asBoolean()).isTrue();
			assertThat(isInWishlistAfterViewing(OWNER, 101)).isTrue();
			assertThat(jdbc.queryForObject("SELECT status FROM accommodation WHERE id = 101", String.class))
				.isEqualTo("PUBLISHED");
		}

		@Test
		@DisplayName("게시가 중단된 숙소의 연결도 지울 수 있다")
		void removesHiddenAccommodationLink() {
			insertPublished(101);
			long wishlistId = createWishlist(OWNER, "여행");
			long linkId = add(OWNER, wishlistId, 101);
			changeStatus(101, "UNPUBLISHED");

			assertThat(remove(OWNER, linkId).status()).isEqualTo(200);
			assertThat(linkCount(wishlistId)).isZero();
		}
	}

	@Nested
	@DisplayName("목록의 숙소 조회(상세)")
	class DetailTest {

		@ParameterizedTest(name = "요청자 {0}")
		@ValueSource(longs = {OWNER, HOST, ADMIN})
		@DisplayName("다른 회원·호스트·관리자가 남의 목록을 조회하면 없는 목록과 같은 404(W001)이다")
		void hidesOthersList(long requesterId) {
			insertPublished(101);
			long othersList = createWishlist(OTHER, "다른 회원 목록");
			add(OTHER, othersList, 101);

			Response response = detail(requesterId, othersList, "");

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W001");
		}

		@Test
		@DisplayName("아주 큰 없는 목록 ID는 404(W001)이다")
		void reportsHugeMissingId() {
			Response response = detail(OWNER, Long.MAX_VALUE, "");

			assertThat(response.status()).isEqualTo(404);
			assertThat(response.code()).isEqualTo("W001");
		}

		@Test
		@DisplayName("게시되지 않은 숙소는 빠지고 목록 조회 숫자도 같으며, 모두 숨으면 빈 배열과 이름을 준다")
		void hidesUnpublishedAccommodations() {
			insertPublished(101);
			insertPublished(102);
			insertPublished(103);
			long wishlistId = createWishlist(OWNER, "여행");
			long first = add(OWNER, wishlistId, 101);
			long second = add(OWNER, wishlistId, 102);
			add(OWNER, wishlistId, 103);

			changeStatus(103, "UNPUBLISHED");
			assertThat(detailIds(OWNER, wishlistId)).containsExactly(second, first);
			assertThat(summary(OWNER, wishlistId, "").get("wishlist_item_count").asLong()).isEqualTo(2);

			changeStatus(101, "UNPUBLISHED");
			changeStatus(102, "DRAFT");
			JsonNode data = detail(OWNER, wishlistId, "").data();
			assertThat(data.get("wishlist_accommodations")).isEmpty();
			assertThat(data.get("wishlist_name").asString()).isEqualTo("여행");
		}

		@Test
		@DisplayName("비공개였던 숙소가 다시 게시되면 원래 자리에 메모와 함께 나오고 숫자와 저장 여부도 돌아온다")
		void restoresRepublishedAccommodation() {
			insertPublished(101);
			insertPublished(102);
			long wishlistId = createWishlist(OWNER, "여행");
			long first = add(OWNER, wishlistId, 101);
			long second = add(OWNER, wishlistId, 102);
			changeMemo(OWNER, first, "창가");
			changeStatus(101, "UNPUBLISHED");

			changeStatus(101, "PUBLISHED");

			assertThat(detailIds(OWNER, wishlistId)).containsExactly(second, first);
			assertThat(detailItem(OWNER, wishlistId, first).get("memo").asString()).isEqualTo("창가");
			assertThat(summary(OWNER, wishlistId, "").get("wishlist_item_count").asLong()).isEqualTo(2);
			assertThat(state(OWNER, "?accommodationId=101").get("is_in_any_wishlist").asBoolean()).isTrue();
		}

		@Test
		@DisplayName("숨은 항목이 섞여 있어도 각 페이지는 보이는 숙소로 채우고 has_next가 맞다")
		void fillsPagesWithVisibleItems() {
			long wishlistId = createWishlist(OWNER, "여행");
			List<Long> visible = new ArrayList<>();
			for (int index = 0; index < 35; index++) {
				long accommodationId = 200 + index;
				insertPublished(accommodationId);
				long linkId = add(OWNER, wishlistId, accommodationId);
				if (index % 7 < 5) {
					visible.add(linkId);
				} else {
					changeStatus(accommodationId, "UNPUBLISHED");
				}
			}

			JsonNode first = detail(OWNER, wishlistId, "?size=20").data();
			JsonNode second = detail(OWNER, wishlistId,
				"?size=20&cursor=" + first.at("/page_info/next_cursor").asString())
				.data();

			assertThat(first.get("wishlist_accommodations")).hasSize(20);
			assertThat(first.at("/page_info/has_next").asBoolean()).isTrue();
			assertThat(second.get("wishlist_accommodations")).hasSize(5);
			assertThat(second.at("/page_info/has_next").asBoolean()).isFalse();
			List<Long> seen = new ArrayList<>(ids(first.get("wishlist_accommodations"), "wishlist_accommodation_id"));
			seen.addAll(ids(second.get("wishlist_accommodations"), "wishlist_accommodation_id"));
			assertThat(seen).containsExactlyElementsOf(visible.reversed());
		}

		@Test
		@DisplayName("size를 생략하면 20건, size 1과 50은 그 건수만 주고 next_cursor로 이어 받는다")
		void pagesWithSizes() {
			long wishlistId = createWishlist(OWNER, "여행");
			for (int index = 0; index < 51; index++) {
				insertPublished(300 + index);
				add(OWNER, wishlistId, 300 + index);
			}

			JsonNode byDefault = detail(OWNER, wishlistId, "").data();
			JsonNode one = detail(OWNER, wishlistId, "?size=1").data();
			JsonNode fifty = detail(OWNER, wishlistId, "?size=50").data();
			JsonNode rest = detail(OWNER, wishlistId,
				"?size=50&cursor=" + fifty.at("/page_info/next_cursor").asString())
				.data();

			assertThat(byDefault.get("wishlist_accommodations")).hasSize(20);
			assertThat(byDefault.at("/page_info/has_next").asBoolean()).isTrue();
			assertThat(byDefault.at("/page_info/current_size").asInt()).isEqualTo(20);
			assertThat(one.get("wishlist_accommodations")).hasSize(1);
			assertThat(fifty.get("wishlist_accommodations")).hasSize(50);
			assertThat(rest.get("wishlist_accommodations")).hasSize(1);
			assertThat(rest.at("/page_info/has_next").asBoolean()).isFalse();
			assertThat(rest.at("/page_info/next_cursor").isNull()).isTrue();
		}

		@Test
		@DisplayName("페이지 사이에 숙소가 추가·삭제돼도 다음 페이지에 겹치거나 빠지는 항목이 없다")
		void keepsCursorStableAcrossChanges() {
			long wishlistId = createWishlist(OWNER, "여행");
			List<Long> links = new ArrayList<>();
			for (int index = 0; index < 25; index++) {
				insertPublished(400 + index);
				links.add(add(OWNER, wishlistId, 400 + index));
			}
			JsonNode first = detail(OWNER, wishlistId, "?size=20").data();

			insertPublished(500);
			add(OWNER, wishlistId, 500);
			remove(OWNER, links.get(2));
			JsonNode second = detail(OWNER, wishlistId,
				"?size=20&cursor=" + first.at("/page_info/next_cursor").asString())
				.data();

			assertThat(ids(second.get("wishlist_accommodations"), "wishlist_accommodation_id"))
				.containsExactly(links.get(4), links.get(3), links.get(1), links.get(0));
		}
	}
}
