package kr.kro.airbob.core.domain.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.api.controller.ApiControllerAdvice;
import kr.kro.airbob.core.api.controller.v1.reservation.ReservationCommandController;
import kr.kro.airbob.core.api.controller.v1.reservation.ReservationGuestController;
import kr.kro.airbob.core.api.controller.v1.reservation.ReservationHostController;
import kr.kro.airbob.core.api.controller.v1.reservation.request.ReservationRequestDto;
import kr.kro.airbob.core.api.controller.v1.reservation.response.ReservationResponseDto;
import kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto;
import kr.kro.airbob.core.api.security.CurrentMemberIdArgumentResolver;
import kr.kro.airbob.core.domain.accommodation.Accommodation;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.Address;
import kr.kro.airbob.core.domain.accommodation.OccupancyPolicy;
import kr.kro.airbob.core.domain.accommodation.location.TimeZoneResolver;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.coupon.Coupon;
import kr.kro.airbob.core.domain.coupon.DiscountType;
import kr.kro.airbob.core.domain.coupon.MemberCouponFixture;
import kr.kro.airbob.core.domain.coupon.repository.CouponRepository;
import kr.kro.airbob.core.domain.coupon.repository.MemberCouponRepository;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.domain.reservation.inventory.ReservationInventorySeeder;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.repository.ReservationRepository;
import kr.kro.airbob.core.domain.search.AccommodationDocument;
import kr.kro.airbob.core.domain.search.AccommodationDocumentReader;
import kr.kro.airbob.core.domain.search.AccommodationSearchService;
import kr.kro.airbob.core.domain.search.AccommodationSearchSnapshotReader;
import kr.kro.airbob.core.support.context.UserContext;
import kr.kro.airbob.core.support.context.UserInfo;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.PromotionFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 실제 MySQL·서비스·MVC 직렬화
 * 인증은 미리 설정하고 Elasticsearch 전송만 목
 */
@SpringBootTest(properties = "spring.cloud.aws.s3.enabled=false")
@ActiveProfiles("test")
@Import(GlobalTemporalFlowIntegrationTest.TemporalClockConfiguration.class)
@Execution(ExecutionMode.SAME_THREAD)
@DisplayName("MySQL 8.4 시간 경계: 견적·checkout·날짜 재고·상세·검색 원본")
@MockElasticsearchAndS3
class GlobalTemporalFlowIntegrationTest extends ContainerContextTest {

	private static final Instant INITIAL_NOW = Instant.parse("2026-11-15T07:30:00Z");

	@Autowired
	private AdjustableClock clock;
	@Autowired
	private ReservationCommandController commandController;
	@Autowired
	private ReservationGuestController guestController;
	@Autowired
	private ReservationHostController hostController;
	@Autowired
	private ReservationQuoteService quoteService;
	@Autowired
	private ReservationCheckoutService checkoutService;
	@Autowired
	private ReservationRepository reservationRepository;
	@Autowired
	private ReservationInventorySeeder inventorySeeder;
	@Autowired
	private BookingWindowProvider bookingWindowProvider;
	@Autowired
	private MemberRepository memberRepository;
	@Autowired
	private CouponRepository couponRepository;
	@Autowired
	private MemberCouponRepository memberCouponRepository;
	@Autowired
	private AccommodationRepository accommodationRepository;
	@Autowired
	private AccommodationSearchSnapshotReader searchReader;
	@Autowired
	private AccommodationSearchService searchService;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private JsonMapper objectMapper;
	@Autowired
	private TimeZoneResolver timeZoneResolver;

	@Autowired
	@Qualifier(AccommodationDocumentReader.SEARCH_CLIENT)
	private ElasticsearchAsyncClient elasticsearchClient;

	private MockMvc mvc;
	private Member host;
	private Member guest;

	@BeforeEach
	void setUp() {
		clock.set(INITIAL_NOW);
		clearRows();
		host = memberRepository.save(Member.builder().email("temporal-host@example.test")
			.nickname("temporal-host").password("synthetic-password-hash").build());
		guest = memberRepository.save(Member.builder().email("temporal-guest@example.test")
			.nickname("temporal-guest").password("synthetic-password-hash").build());
		UserContext.set(new UserInfo(guest.getId()));
		mvc = MockMvcBuilders.standaloneSetup(commandController, guestController, hostController)
			.setControllerAdvice(new ApiControllerAdvice())
			.setCustomArgumentResolvers(new CurrentMemberIdArgumentResolver())
			.setMessageConverters(new JacksonJsonHttpMessageConverter(objectMapper)).build();
	}

	@AfterEach
	void tearDown() {
		UserContext.clear();
		clearRows();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("kr.kro.airbob.core.domain.reservation.GlobalTemporalCases#stays")
	void fixedFutureAndDstCasesSurviveQuoteCheckoutSqlReadAndReservationDetail(
		GlobalTemporalCases.Stay expected) throws Exception {
		clock.set(expected.decisionAt());
		Accommodation accommodation = fixture(expected, 120_000L);
		assertSeedHorizon(accommodation, expected);
		assertThat(bookingWindowProvider.currentFor(expected.zone()).startInclusive()).isEqualTo(expected.localToday());
		assertThat(jdbc.queryForObject("SELECT VERSION()", String.class)).startsWith("8.4.");
		assertThat(jdbc.queryForObject("SELECT @@session.time_zone", String.class)).isIn("+00:00", "UTC");

		String quoteUid = quote(accommodation, expected, 120_000L, null);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_inventory_day WHERE state <> 'FREE'",
			Long.class)).isZero();
		String reservationUid = checkout(quoteUid, expected, "paid-" + expected.label(), "PAYMENT_PENDING");
		Reservation persisted = reservationRepository.findByReservationUid(UUID.fromString(reservationUid))
			.orElseThrow();
		assertThat(persisted.getCheckInAt()).isEqualTo(expected.checkInAt());
		assertThat(persisted.getCheckOutAt()).isEqualTo(expected.checkOutAt());
		assertThat(persisted.getTimeZoneId()).isEqualTo(expected.zone());
		assertThat(persisted.getExpiresAt()).isEqualTo(expected.decisionAt().plusSeconds(900));
		assertThat(persisted.getTotalPrice()).isEqualTo(120_000L * expected.nights());
		assertThat(jdbc.<LocalDateTime>queryForObject("SELECT check_in_at FROM reservation WHERE id = ?",
			(rs, row) -> rs.getObject(1, LocalDateTime.class), persisted.getId()))
			.isEqualTo(LocalDateTime.ofInstant(expected.checkInAt(), ZoneOffset.UTC));
		assertThat(jdbc.<LocalDateTime>queryForObject("SELECT check_out_at FROM reservation WHERE id = ?",
			(rs, row) -> rs.getObject(1, LocalDateTime.class), persisted.getId()))
			.isEqualTo(LocalDateTime.ofInstant(expected.checkOutAt(), ZoneOffset.UTC));
		assertOwnedLocalNights(accommodation, persisted.getId(), expected, "HOLD");

		// 전액 정액 쿠폰으로 0원 체크아웃, 외부 결제사 없이 실제 확정 경로를 거침
		// 기본 가격은 1원 이상이라 쿠폰으로 0원 구성
		Accommodation complimentary = fixture(expected, 120_000L);
		long fullDiscountCouponId = issueFullDiscountCoupon(120_000L * expected.nights());
		String freeQuote = quote(complimentary, expected, 120_000L, fullDiscountCouponId);
		String freeReservationUid = checkout(freeQuote, expected, "free-" + expected.label(), "CONFIRMED");
		Reservation confirmed = reservationRepository.findByReservationUid(UUID.fromString(freeReservationUid))
			.orElseThrow();
		assertOwnedLocalNights(complimentary, confirmed.getId(), expected, "OCCUPIED");
		// 호스트 상세가 결제 대기 예약을 감추므로 확정 예약으로 게스트·호스트 상세 확인
		assertGuestAndHostDetail(freeReservationUid, expected);
		AccommodationDocument document = searchReader.read(complimentary.getAccommodationUid()).document()
			.orElseThrow();
		assertThat(document.timeZoneId()).isEqualTo(expected.zone());
		assertThat(document.reservationRanges()).singleElement().satisfies(range -> {
			assertThat(range.gte()).isEqualTo(expected.checkIn());
			assertThat(range.lt()).isEqualTo(expected.checkOut());
		});
		assertSearchRequestUsesLocalDatesAndRealEligibility(expected);
	}

	@Test
	void gapAtEitherStayEndpointRejectsQuoteWithoutAnyReservationOrOwnedInventory() {
		clock.set(Instant.parse("2026-03-01T12:00:00Z"));
		// 체크아웃은 체크인보다 늦을 수 없어 공백이 아닌 다음 날 02:00
		Accommodation checkInGap = fixture("America/New_York", LocalTime.of(2, 30), LocalTime.of(2, 0), 120_000);
		Accommodation checkOutGap = fixture("America/New_York", LocalTime.of(15, 0), LocalTime.of(2, 30), 120_000);

		assertThatThrownBy(
			() -> ReservationResponseDto.Quote.from(quoteService.createQuote(new NewReservationQuote(checkInGap.getId(),
				LocalDate.of(2026, 3, 8), LocalDate.of(2026, 3, 9), 2, null), guest.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_LOCAL_TIME_INVALID));
		assertThatThrownBy(
			() -> ReservationResponseDto.Quote
				.from(quoteService.createQuote(new NewReservationQuote(checkOutGap.getId(),
					LocalDate.of(2026, 3, 7), LocalDate.of(2026, 3, 8), 2, null), guest.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.RESERVATION_LOCAL_TIME_INVALID));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation_quote", Long.class)).isZero();
		assertThat(reservationRepository.count()).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_inventory_day WHERE state <> 'FREE'",
			Long.class)).isZero();
	}

	@Test
	void checkoutRevalidatesGapAfterQuoteAndRollsBackOwnershipAndIdempotencyClaim() {
		clock.set(Instant.parse("2026-03-01T12:00:00Z"));
		for (boolean checkInGap : List.of(true, false)) {
			Accommodation accommodation = fixture("America/New_York", LocalTime.of(15, 0), LocalTime.of(11, 0),
				120_000);
			LocalDate checkIn = LocalDate.of(2026, 3, checkInGap ? 8 : 7);
			LocalDate checkOut = LocalDate.of(2026, 3, checkInGap ? 9 : 8);
			var quote = ReservationResponseDto.Quote
				.from(quoteService.createQuote(new NewReservationQuote(accommodation.getId(), checkIn,
					checkOut, 2, null), guest.getId()));
			String timeColumn = checkInGap ? "check_in_time" : "check_out_time";
			// 체크인을 당길 때는 체크아웃이 체크인보다 늦을 수 없어 공백이 아닌 다음 날 02:00으로 함께 변경
			jdbc.update(checkInGap
				? "UPDATE accommodation SET check_in_time = '02:30:00', check_out_time = '02:00:00' WHERE id = ?"
				: "UPDATE accommodation SET check_out_time = '02:30:00' WHERE id = ?", accommodation.getId());

			assertThatThrownBy(() -> ReservationResponseDto.Ready.from(checkoutService.checkout(
				new ReservationRequestDto.Checkout(quote.quoteUid(), null).toCheckout(), guest.getId(),
				"gap-changed-" + timeColumn)))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType())
						.isEqualTo(ErrorType.RESERVATION_LOCAL_TIME_INVALID));
		}
		assertThat(reservationRepository.count()).isZero();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservation_checkout_request", Long.class)).isZero();
		assertThat(jdbc.queryForObject(
			"SELECT COUNT(*) FROM reservation_quote WHERE reservation_id IS NULL AND checked_out_at IS NULL",
			Long.class)).isEqualTo(2);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_inventory_day WHERE state <> 'FREE'",
			Long.class)).isZero();
	}

	@Test
	void sameUtcInstantAcceptsSeoulAndRejectsNewYorkAtIndependentThreeMonthBoundary() {
		clock.set(Instant.parse("2026-08-12T01:00:00Z"));
		Accommodation seoul = fixture("Asia/Seoul", LocalTime.of(15, 0), LocalTime.of(11, 0), 120_000);
		Accommodation newYork = fixture("America/New_York", LocalTime.of(15, 0), LocalTime.of(11, 0), 120_000);
		LocalDate checkIn = LocalDate.of(2026, 11, 11);
		LocalDate checkOut = LocalDate.of(2026, 11, 12);

		assertThat(ReservationResponseDto.Quote
			.from(quoteService.createQuote(new NewReservationQuote(seoul.getId(), checkIn, checkOut,
				2, null), guest.getId()))
			.nights()).isOne();
		assertThatThrownBy(
			() -> ReservationResponseDto.Quote.from(quoteService.createQuote(new NewReservationQuote(newYork.getId(),
				checkIn, checkOut, 2, null), guest.getId())))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType())
					.isEqualTo(ErrorType.RESERVATION_OUTSIDE_BOOKING_WINDOW));
		assertThat(bookingWindowProvider.eligibleTimeZonesForStay(checkIn, checkOut).timeZoneIds())
			.contains("Asia/Seoul").doesNotContain("America/New_York");
	}

	private Accommodation fixture(GlobalTemporalCases.Stay expected, long nightlyPrice) {
		return fixture(expected.zone(), expected.checkInTime(), expected.checkOutTime(), nightlyPrice);
	}

	private Accommodation fixture(String zone, LocalTime checkIn, LocalTime checkOut, long nightlyPrice) {
		FixtureLocation location = switch (zone) {
			case "America/Vancouver" -> new FixtureLocation("Canada", 49.2827, -123.1207);
			case "Asia/Seoul" -> new FixtureLocation("South Korea", 37.5665, 126.9780);
			case "America/New_York" -> new FixtureLocation("United States", 40.7128, -74.0060);
			case "America/Chicago" -> new FixtureLocation("United States", 41.8781, -87.6298);
			case "Australia/Sydney" -> new FixtureLocation("Australia", -33.8688, 151.2093);
			case "Australia/Adelaide" -> new FixtureLocation("Australia", -34.9285, 138.6007);
			default -> throw new IllegalArgumentException("Missing fixed temporal fixture coordinates: " + zone);
		};
		assertThat(timeZoneResolver.resolve(location.latitude(), location.longitude())).contains(ZoneId.of(zone));
		return new TransactionTemplate(transactionManager).execute(status -> {
			Accommodation accommodation = accommodationRepository.save(Accommodation.builder()
				.name("Temporal " + zone).basePrice(nightlyPrice).currency("KRW")
				.address(Address.builder().city("서울").street("양화로").postalCode("04000").country(location.country())
					.latitude(location.latitude())
					.longitude(location.longitude()).build())
				.occupancyPolicy(OccupancyPolicy.builder().infantOccupancy(0).petOccupancy(0).maxOccupancy(4).build())
				.member(host)
				.checkInTime(checkIn).checkOutTime(checkOut).timeZoneId(zone)
				.status(AccommodationStatus.PUBLISHED)
				.description("설명")
				.type("HOUSE").build());
			inventorySeeder.seedCurrentHorizon(accommodation);
			return accommodation;
		});
	}

	private void assertSeedHorizon(Accommodation accommodation, GlobalTemporalCases.Stay expected) {
		assertThat(jdbc.<LocalDate>queryForObject(
			"SELECT MIN(stay_date) FROM accommodation_inventory_day WHERE accommodation_id = ?",
			(rs, row) -> rs.getDate(1).toLocalDate(), accommodation.getId())).isEqualTo(expected.localToday());
		assertThat(jdbc.<LocalDate>queryForObject(
			"SELECT MAX(stay_date) FROM accommodation_inventory_day WHERE accommodation_id = ?",
			(rs, row) -> rs.getDate(1).toLocalDate(), accommodation.getId()))
			.isEqualTo(expected.seedEnd().minusDays(1));
	}

	private long issueFullDiscountCoupon(long discountAmount) {
		Coupon coupon = couponRepository.save(Coupon.builder()
			.promotionId(PromotionFixture.insert(jdbc))
			.eventDate(LocalDate.of(2025, 1, 1))
			.name("전액 할인")
			.discountType(DiscountType.FIXED_AMOUNT)
			.discountValue(Math.toIntExact(discountAmount))
			.issueStartAt(LocalDateTime.of(2000, 1, 1, 0, 0))
			.issueEndAt(LocalDateTime.of(2100, 1, 1, 0, 0))
			.usableFrom(LocalDateTime.of(2000, 1, 1, 0, 0))
			.usableUntil(LocalDateTime.of(2100, 1, 1, 0, 0))
			.isActive(true)
			.build());
		memberCouponRepository.save(MemberCouponFixture.issued(guest, coupon));
		return coupon.getId();
	}

	private String quote(Accommodation accommodation, GlobalTemporalCases.Stay expected, long nightlyPrice,
		Long couponId) throws Exception {
		String response = mvc.perform(post("/api/v1/reservation-quotes").contentType(MediaType.APPLICATION_JSON)
			.content(objectMapper.writeValueAsBytes(new ReservationRequestDto.Quote(accommodation.getId(),
				expected.checkIn(), expected.checkOut(), 2, couponId))))
			.andExpect(status().isCreated()).andExpect(jsonPath("$.data.inventory_held").value(false))
			.andExpect(jsonPath("$.data.nights").value(expected.nights()))
			.andExpect(jsonPath("$.data.subtotal").value(nightlyPrice * expected.nights()))
			.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(response).path("data").path("quote_uid").asString();
	}

	private String checkout(String quoteUid, GlobalTemporalCases.Stay expected, String key, String expectedStatus)
		throws Exception {
		String response = mvc.perform(post("/api/v1/reservations").header("Idempotency-Key", key)
			.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(
				new ReservationRequestDto.Checkout(UUID.fromString(quoteUid), null))))
			.andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value(expectedStatus))
			.andExpect(jsonPath("$.data.check_in").value(expected.checkIn().toString()))
			.andExpect(jsonPath("$.data.check_out").value(expected.checkOut().toString()))
			.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(response).path("data").path("reservation_uid").asString();
	}

	private void assertOwnedLocalNights(Accommodation accommodation, long owner, GlobalTemporalCases.Stay expected,
		String expectedState) {
		List<LocalDate> dates = jdbc.query("SELECT stay_date FROM accommodation_inventory_day "
			+ "WHERE accommodation_id = ? AND reservation_id = ? AND state = ? ORDER BY stay_date",
			(rs, row) -> rs.getDate(1).toLocalDate(), accommodation.getId(), owner, expectedState);
		assertThat(dates).hasSize(Math.toIntExact(expected.nights()))
			.containsExactlyElementsOf(expected.checkIn().datesUntil(expected.checkOut()).toList());
		assertThat(jdbc.queryForObject("SELECT state FROM accommodation_inventory_day "
			+ "WHERE accommodation_id = ? AND stay_date = ?", String.class, accommodation.getId(), expected.checkOut()))
			.isEqualTo("FREE");
	}

	private void assertGuestAndHostDetail(String reservationUid, GlobalTemporalCases.Stay expected) throws Exception {
		for (boolean hostView : List.of(false, true)) {
			UserContext.set(new UserInfo(hostView ? host.getId() : guest.getId()));
			String path = "/api/v1/profile/" + (hostView ? "host" : "guest") + "/reservations/" + reservationUid;
			String response = mvc.perform(get(path)).andExpect(status().isOk())
				.andExpect(jsonPath("$.data.time_zone_id").value(expected.zone()))
				.andReturn().getResponse().getContentAsString();
			JsonNode data = objectMapper.readTree(response).path("data");
			assertThat(LocalDateTime.parse(data.path("check_in_date_time").asString()))
				.isEqualTo(expected.checkIn().atTime(expected.checkInTime()));
			assertThat(LocalDateTime.parse(data.path("check_out_date_time").asString()))
				.isEqualTo(expected.checkOut().atTime(expected.checkOutTime()));
		}
		UserContext.set(new UserInfo(guest.getId()));
	}

	private void assertSearchRequestUsesLocalDatesAndRealEligibility(GlobalTemporalCases.Stay expected)
		throws Exception {
		SearchResponse<AccommodationDocument> emptyResponse = SearchResponse.of(response -> response.took(1)
			.timedOut(false).shards(shards -> shards.total(1).successful(1).failed(0))
			.hits(hits -> hits.hits(List.of())));
		given(elasticsearchClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.completedFuture(emptyResponse));
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Temporal");
		request.setCheckIn(expected.checkIn());
		request.setCheckOut(expected.checkOut());
		searchService.getSearchResults(request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
			0, null);
		ArgumentCaptor<SearchRequest> captured = ArgumentCaptor.forClass(SearchRequest.class);
		then(elasticsearchClient).should().search(captured.capture(), eq(AccommodationDocument.class));
		Query query = captured.getValue().query();
		assertThat(query.bool().filter()).anySatisfy(filter -> {
			assertThat(filter.isTerms()).isTrue();
			assertThat(filter.terms().field()).isEqualTo("timeZoneId");
			assertThat(filter.terms().terms().value()).extracting(value -> value.stringValue())
				.contains(expected.zone());
		});
		assertThat(query.bool().mustNot()).anySatisfy(excluded -> {
			assertThat(excluded.isRange()).isTrue();
			assertThat(excluded.range().date().gte()).isEqualTo(expected.checkIn().toString());
			assertThat(excluded.range().date().lt()).isEqualTo(expected.checkOut().toString());
		});
	}

	private void clearRows() {
		for (String table : List.of("reservation_checkout_request", "reservation_quote", "outbox",
			"reservation_history", "member_coupon", "accommodation_inventory_day", "reservation", "coupon",
			"accommodation", "member", "address", "occupancy_policy")) {
			jdbc.update("DELETE FROM " + table);
		}
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TemporalClockConfiguration {
		@Bean
		@Primary
		AdjustableClock temporalClock() {
			return new AdjustableClock();
		}
	}

	static final class AdjustableClock extends Clock {
		private final AtomicReference<Instant> instant = new AtomicReference<>(INITIAL_NOW);

		void set(Instant value) {
			instant.set(value);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return Clock.fixed(instant(), zone);
		}

		@Override
		public Instant instant() {
			return instant.get();
		}
	}

	private record FixtureLocation(String country, double latitude, double longitude) {
	}
}
