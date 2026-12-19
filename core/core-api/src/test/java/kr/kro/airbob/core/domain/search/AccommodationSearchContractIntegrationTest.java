package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.Refresh;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.json.jackson.Jackson3JsonpMapper;
import co.elastic.clients.transport.rest5_client.Rest5ClientTransport;
import co.elastic.clients.transport.rest5_client.low_level.Rest5Client;
import kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto.Condition;
import kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto.MapBounds;
import kr.kro.airbob.core.api.controller.v1.search.response.AccommodationSearchResponseDto.AccommodationSearchInfos;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.search.infrastructure.elasticsearch.ElasticsearchAccommodationIndexAliasBootstrap;
import kr.kro.airbob.core.domain.search.port.SearchWishlistReader;
import kr.kro.airbob.testsupport.SharedElasticsearch;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;

@Tag("context")
@ExtendWith(SharedElasticsearch.CleanupExtension.class)
class AccommodationSearchContractIntegrationTest {

	// 공유 ES(배포와 같은 고정 버전·Nori 플러그인·매핑)로 실제 검색 연산 검증

	private static Rest5ClientTransport transport;
	private static ElasticsearchClient client;
	private SearchWishlistReader wishlists;
	private AccommodationSearchService service;

	@BeforeAll
	static void connect() {
		var rest = Rest5Client.builder(URI.create(SharedElasticsearch.uri())).build();
		var mapper = JsonMapper.builderWithJackson2Defaults()
			.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
		transport = new Rest5ClientTransport(rest, new Jackson3JsonpMapper(mapper));
		client = new ElasticsearchClient(transport);
		new ElasticsearchAccommodationIndexAliasBootstrap(client).ensureReady();
	}

	@AfterAll
	static void disconnect() throws Exception {
		if (transport != null)
			transport.close();
	}

	@BeforeEach
	void fixture() throws Exception {
		client.deleteByQuery(
			request -> request.index("accommodations").query(query -> query.matchAll(all -> all)).refresh(true));
		wishlists = mock(SearchWishlistReader.class);
		service = new AccommodationSearchService(new AccommodationDocumentReader(client), wishlists,
			new BookingWindowProvider(Clock.fixed(Instant.parse("2027-01-10T03:00:00Z"), ZoneOffset.UTC)));
		index(List.of(
			card(1, "서울", 100_000, 2, 1, 0, 37.5, 127.0, "PUBLISHED", "APT", List.of("WIFI"),
				List.of(AccommodationDocument.DateRange.builder().gte(LocalDate.parse("2027-01-11"))
					.lt(LocalDate.parse("2027-01-13")).build())),
			card(2, "서울", 200_000, 4, 2, 1, 37.6, 127.1, "PUBLISHED", "HOUSE", List.of("PARKING"), List.of()),
			card(3, "부산", 150_000, 6, 0, 2, 35.1, 129.0, "PUBLISHED", "HOUSE", List.of(), List.of()),
			card(4, "서울", 100_000, 4, 2, 1, 37.5, 127.0, "DRAFT", "APT", List.of(), List.of()),
			card(5, "태평양", 100_000, 2, 0, 0, 0.0, 175.0, "PUBLISHED", "HOUSE", List.of(), List.of()),
			card(6, "태평양", 100_000, 2, 0, 0, 0.0, -175.0, "PUBLISHED", "HOUSE", List.of(), List.of())));
	}

	@Test
	void destinationOrCompleteMapBoundsAreNeededEvenWhenOtherFiltersExist() {
		var request = request(null);
		request.setMinPrice(0);
		assertThat(search(request, new MapBounds(), 0, null).staySearchResultListing()).isEmpty();
		request.setDestination("  ");
		assertThat(search(request, new MapBounds(), 0, null).pageInfo().totalElements()).isZero();
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("유니코드 공백만인 목적지는 생략과 같아 지도 좌표만으로 검색한다")
	void unicodeBlankDestinationIsTheSameAsNoDestination() {
		for (String blank : List.of("\u3000", "\u00A0", "\u2003\u0085")) {
			assertIds(search(request(blank), bounds(38, 126, 37, 128), 0, null), 1L, 2L);
			assertThat(search(request(blank), new MapBounds(), 0, null).pageInfo().totalElements()).isZero();
		}
	}

	@Test
	@DisplayName("목적지는 상세 주소를 검색하지 않고 도시·구/군·도로·국가·이름·설명만 검색한다")
	void destinationDoesNotSearchAddressDetail() throws Exception {
		index(List.of(AccommodationDocument.builder().id("search-test-detail").accommodationId(50L)
			.name("숙소").city("제주").street("연동로").addressDetail("한라빌딩 302호").country("대한민국")
			.basePrice(100_000L).currency("KRW").status("PUBLISHED").timeZoneId("Asia/Seoul").maxGuests(2)
			.location(AccommodationDocument.Location.builder().lat(33.5).lon(126.5).build()).build()));

		assertIds(search(request("한라빌딩"), new MapBounds(), 0, null));
		assertIds(search(request("연동로"), new MapBounds(), 0, null), 50L);
	}

	@Test
	@DisplayName("점수가 같으면 숙소 ID 오름차순이라 쪽을 넘겨도 같은 숙소가 겹치거나 빠지지 않는다")
	void sameScoreResultsAreOrderedByAccommodationIdAcrossPages() throws Exception {
		// 색인 순서(ID 내림차순)가 같은 점수의 순서가 되지 않는지 보려고 거꾸로 색인
		index(java.util.stream.LongStream.rangeClosed(2001, 2040).map(id -> 4041 - id).mapToObj(id -> card(id,
			"제주", 100_000, 2, 0, 0, 33.5, 126.5, "PUBLISHED", "APT", List.of(), List.of())).toList());

		List<Long> ids = new java.util.ArrayList<>();
		for (int page = 0; page <= 2; page++) {
			search(request("제주"), new MapBounds(), page, null).staySearchResultListing()
				.forEach(card -> ids.add(card.id()));
		}

		assertThat(ids).containsExactlyElementsOf(java.util.stream.LongStream.rangeClosed(2001, 2040).boxed().toList());
	}

	@Test
	@DisplayName("최대 길이(100자)의 목적지는 글자마다 낱말이 갈라져도 Elasticsearch 절 한도를 넘지 않아 이름에 1이 든 숙소를 찾는다")
	void searchesDestinationOfMaximumLength() {
		assertIds(search(request("a1".repeat(50)), new MapBounds(), 0, null), 1L);
	}

	@Test
	void combinesDestinationAndMap() {
		var request = request("서울");
		assertIds(search(request, bounds(38, 126, 37, 128), 0, null), 1L, 2L);
		assertIds(search(request, bounds(36, 128, 34, 130), 0, null));
	}

	@Test
	void priceBoundariesAreInclusiveAndGuestInfantAndPetCapacitiesAreSeparate() {
		var price = request("서울");
		price.setMinPrice(100_000);
		price.setMaxPrice(100_000);
		assertIds(search(price, new MapBounds(), 0, null), 1L);
		var guests = request("서울");
		guests.setAdultOccupancy(2);
		guests.setChildOccupancy(1);
		assertIds(search(guests, new MapBounds(), 0, null), 2L);
		var infants = request("서울");
		infants.setInfantOccupancy(2);
		assertIds(search(infants, new MapBounds(), 0, null), 2L);
		var pets = request("서울");
		pets.setPetOccupancy(1);
		assertIds(search(pets, new MapBounds(), 0, null), 2L);
	}

	@Test
	void datesExcludeOverlapsAndAllowAnAdjacentCheckoutOrCheckin() {
		var request = request("서울");
		request.setCheckIn(LocalDate.parse("2027-01-12"));
		request.setCheckOut(LocalDate.parse("2027-01-13"));
		assertIds(search(request, new MapBounds(), 0, null), 2L);
		request.setCheckIn(LocalDate.parse("2027-01-13"));
		request.setCheckOut(LocalDate.parse("2027-01-14"));
		assertIds(search(request, new MapBounds(), 0, null), 1L, 2L);
		request.setCheckIn(LocalDate.parse("2027-01-10"));
		request.setCheckOut(LocalDate.parse("2027-01-11"));
		assertIds(search(request, new MapBounds(), 0, null), 1L, 2L);
		request.setCheckIn(LocalDate.parse("2000-01-10"));
		request.setCheckOut(LocalDate.parse("2000-01-11"));
		assertIds(search(request, new MapBounds(), 0, null));
	}

	@Test
	void mapBoundsCrossingTheDateLineIncludeBothSides() {
		assertIds(search(request(null), bounds(10, 170, -10, -170), 0, null), 5L, 6L);
	}

	@Test
	void aLargeGuestSumCannotOverflowAndRemoveTheCapacityFilter() {
		var request = request("서울");
		request.setAdultOccupancy(Integer.MAX_VALUE);
		request.setChildOccupancy(0);
		assertIds(search(request, new MapBounds(), 0, null));
		request.setChildOccupancy(1);
		assertIds(search(request, new MapBounds(), 0, null));
		request.setChildOccupancy(Integer.MAX_VALUE);
		assertIds(search(request, new MapBounds(), 0, null));
		request.setAdultOccupancy(null);
		assertIds(search(request, new MapBounds(), 0, null));
	}

	@Test
	void emptyLaterPageRetainsTheKnownTotalAndPreviousPageLink() {
		var result = search(request("서울"), new MapBounds(), 1, null);
		assertThat(result.staySearchResultListing()).isEmpty();
		assertThat(result.pageInfo().totalElements()).isEqualTo(2);
		assertThat(result.pageInfo().totalPages()).isEqualTo(1);
		assertThat(result.pageInfo().currentPage()).isEqualTo(1);
		assertThat(result.pageInfo().hasPrevious()).isTrue();
		assertThat(result.pageInfo().hasNext()).isFalse();
	}

	@Test
	void lastAccessiblePageDoesNotAdvertiseAnotherPageEvenWhenMoreResultsExist() throws Exception {
		index(java.util.stream.IntStream.range(1000, 1300).mapToObj(id -> card(id, "서울", 100_000, 2, 0, 0,
			37.5, 127.0, "PUBLISHED", "APT", List.of(), List.of())).toList());
		var first = search(request("서울"), new MapBounds(), 0, null);
		assertThat(first.pageInfo().totalElements()).isEqualTo(302);
		assertThat(first.pageInfo().totalPages()).isEqualTo(15);
		assertThat(first.pageInfo().hasNext()).isTrue();
		var last = search(request("서울"), new MapBounds(), 14, null);
		assertThat(last.staySearchResultListing()).hasSize(18);
		assertThat(last.pageInfo().totalElements()).isEqualTo(302);
		assertThat(last.pageInfo().hasNext()).isFalse();
		assertThat(last.pageInfo().isLast()).isTrue();
	}

	@Test
	void anonymousSearchSkipsMembershipAndAuthenticatedSearchUsesOnlyTheSessionMember() {
		var anonymous = search(request("서울"), new MapBounds(), 0, null);
		assertThat(anonymous.staySearchResultListing()).allSatisfy(card -> assertThat(card.isInWishlist()).isFalse());
		then(wishlists).shouldHaveNoInteractions();
		given(wishlists.readWishlistedAccommodationIds(eq(7L), anyList())).willReturn(Set.of(2L));
		var authenticated = search(request("서울"), new MapBounds(), 0, 7L);
		assertThat(authenticated.staySearchResultListing())
			.allSatisfy(card -> assertThat(card.isInWishlist()).isEqualTo(card.id() == 2));
	}

	private AccommodationSearchInfos search(Condition request, MapBounds bounds, int page,
		Long memberId) {
		return AccommodationSearchInfos
			.from(service.getSearchResults(request.toCondition(bounds), page, memberId));
	}

	private void assertIds(AccommodationSearchInfos response, Long... ids) {
		assertThat(response.staySearchResultListing()).extracting(card -> card.id()).containsExactlyInAnyOrder(ids);
	}

	private Condition request(String destination) {
		var request = new Condition();
		request.setDestination(destination);
		return request;
	}

	private MapBounds bounds(double top, double left, double bottom, double right) {
		var bounds = new MapBounds();
		bounds.setTopLeftLat(top);
		bounds.setTopLeftLng(left);
		bounds.setBottomRightLat(bottom);
		bounds.setBottomRightLng(right);
		return bounds;
	}

	private AccommodationDocument card(long id, String city, long price, int guests, int infants, int pets,
		double latitude, double longitude, String status, String type, List<String> amenities,
		List<AccommodationDocument.DateRange> ranges) {
		return AccommodationDocument.builder().id("search-test-" + id).accommodationId(id).name(city + " 숙소 " + id)
			.city(city).country("대한민국").basePrice(price).currency("KRW").type(type).status(status)
			.timeZoneId("Asia/Seoul")
			.location(AccommodationDocument.Location.builder().lat(latitude).lon(longitude).build())
			.maxGuests(guests).maxInfants(infants).maxPets(pets).amenityTypes(amenities).reservationRanges(ranges)
			.build();
	}

	private void index(List<AccommodationDocument> documents) throws Exception {
		var bulk = new BulkRequest.Builder().refresh(Refresh.True);
		for (var document : documents)
			bulk.operations(operation -> operation
				.index(index -> index.index("accommodations").id(document.id()).document(document)));
		assertThat(client.bulk(bulk.build()).errors()).isFalse();
	}
}
