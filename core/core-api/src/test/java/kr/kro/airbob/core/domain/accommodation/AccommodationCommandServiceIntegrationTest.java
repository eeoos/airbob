package kr.kro.airbob.core.domain.accommodation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import java.sql.Time;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import kr.kro.airbob.ContainerContextTest;
import kr.kro.airbob.core.domain.accommodation.cache.invalidation.AccommodationDetailCacheInvalidationPublisher;
import kr.kro.airbob.core.domain.accommodation.location.GeocodeResult;
import kr.kro.airbob.core.domain.accommodation.location.GeocodingGateway;
import kr.kro.airbob.core.domain.accommodation.location.TimeZoneResolver;
import kr.kro.airbob.core.domain.accommodation.port.AccommodationInventorySeeder;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.commoncode.CommonCodeAdminService;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroupPatch;
import kr.kro.airbob.core.domain.commoncode.CommonCodeGroups;
import kr.kro.airbob.core.domain.commoncode.CommonCodePatch;
import kr.kro.airbob.core.domain.commoncode.NewCommonCode;
import kr.kro.airbob.core.domain.member.Member;
import kr.kro.airbob.core.domain.member.repository.MemberRepository;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorField;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.MockElasticsearchAndS3;
import kr.kro.airbob.testsupport.SharedContainers;

@DisplayName("숙소 초안·수정·게시·게시 중단·삭제 명세 시나리오(MySQL)")
@SpringBootTest(properties = {"spring.cloud.aws.s3.enabled=false", "accommodation.detail-cache.enabled=false"})
@MockElasticsearchAndS3
@ActiveProfiles("test")
class AccommodationCommandServiceIntegrationTest extends ContainerContextTest {

	private static final String OK = "ok";
	private static final String SEEDING_FAILURE = "injected seeding failure";
	private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
	/** 서울 현지 2030-01-10 10:00 */
	private static final Instant NOW = Instant.parse("2030-01-10T01:00:00Z");
	/** 서울 현지 2030-01-10 11:00, 오늘 체크아웃 */
	private static final Instant TODAY_CHECK_OUT = Instant.parse("2030-01-10T02:00:00Z");
	private static final Instant TOMORROW_CHECK_OUT = TODAY_CHECK_OUT.plus(Duration.ofDays(1));
	private static final GeocodeResult SEOUL_POINT = new GeocodeResult.Found(37.5665, 126.978);
	private static final GeocodeResult NEW_YORK_POINT = new GeocodeResult.Found(40.7128, -74.006);
	private static final NewAddress SEOUL_ADDRESS = new NewAddress("04000", "대한민국", "서울특별시", "서울", "마포구", "양화로",
		null);

	@Autowired
	AccommodationCommandService service;
	@Autowired
	AccommodationRepository accommodationRepository;
	@Autowired
	MemberRepository memberRepository;
	@Autowired
	PlatformTransactionManager transactionManager;
	@Autowired
	JdbcTemplate jdbc;
	@Autowired
	CommonCodeAdminService commonCodeAdminService;
	@MockitoBean
	Clock clock;
	@MockitoBean
	GeocodingGateway geocoding;
	@MockitoSpyBean
	TimeZoneResolver timeZoneResolver;
	@MockitoSpyBean
	AccommodationReader accommodationReader;
	@MockitoSpyBean
	AccommodationInventorySeeder inventorySeeder;
	@MockitoSpyBean
	AccommodationDetailCacheInvalidationPublisher cacheInvalidationPublisher;

	private long host;
	private long guest;
	private long outboxBaseline;

	@BeforeEach
	void setUp() {
		at(NOW);
		given(clock.getZone()).willReturn(ZoneOffset.UTC);
		given(geocoding.getCoordinates(anyString())).willReturn(SEOUL_POINT);
		host = createMember();
		guest = createMember();
		outboxBaseline = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM outbox", Long.class);
	}

	@Nested
	@DisplayName("초안 생성")
	class CreateTest {

		@Test
		@DisplayName("세션 회원의 DRAFT를 만들고 체크인 15:00, 체크아웃 11:00, 통화 KRW로 채운다")
		void createsDraftWithDefaults() {
			long id = service.createAccommodation(host);

			assertThat(jdbc.queryForMap("SELECT member_id, status, currency FROM accommodation WHERE id = ?", id))
				.containsEntry("member_id", host)
				.containsEntry("status", "DRAFT")
				.containsEntry("currency", "KRW");
			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(11, 0));
		}

		@Test
		@DisplayName("두 번 부르면 서로 다른 초안 둘이 생기고 먼저 만든 초안은 그대로다")
		void createsAnotherDraft() {
			long first = service.createAccommodation(host);
			update(first, patch().name("첫 초안"));

			long second = service.createAccommodation(host);

			assertThat(second).isNotEqualTo(first);
			assertThat(name(first)).isEqualTo("첫 초안");
		}
	}

	@Nested
	@DisplayName("수정")
	class UpdateTest {

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "PUBLISHED", "UNPUBLISHED"})
		@DisplayName("보낸 필드만 바꾸고 상태와 생략한 필드는 그대로 둔다")
		void changesOnlySentFields(String status) {
			long id = accommodation(status);

			update(id, patch().name("새 이름"));

			assertThat(jdbc.queryForMap("SELECT name, description, base_price, status FROM accommodation WHERE id = ?",
				id))
				.containsEntry("name", "새 이름")
				.containsEntry("description", "설명")
				.containsEntry("base_price", 100_000L)
				.containsEntry("status", status);
		}

		@Test
		@DisplayName("체크인과 체크아웃을 함께 보내 순서가 어긋나면 400(A012)과 check_out_time이고 두 시간 그대로다")
		void rejectsReversedTimesInOneRequest() {
			long id = accommodation("DRAFT");

			assertRejected(() -> update(id, patch().checkIn(11, 0).checkOut(15, 0)),
				ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN, "check_out_time");

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(11, 0));
		}

		@Test
		@DisplayName("한쪽 시간만 보내 저장된 다른 쪽과 어긋나면 400(A012)이고 field는 보낸 시간이다")
		void namesTheSentTimeWhenOnlyOneIsSent() {
			long id = accommodation("DRAFT");

			assertRejected(() -> update(id, patch().checkIn(10, 0)),
				ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN, "check_in_time");
			assertRejected(() -> update(id, patch().checkOut(16, 0)),
				ErrorType.ACCOMMODATION_CHECK_OUT_AFTER_CHECK_IN, "check_out_time");

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(11, 0));
		}

		@Test
		@DisplayName("체크인과 체크아웃이 같은 시간이면 받는다")
		void acceptsEqualTimes() {
			long id = accommodation("DRAFT");

			update(id, patch().checkIn(12, 0).checkOut(12, 0));

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(12, 0), LocalTime.of(12, 0));
		}

		@Test
		@DisplayName("공통 코드에 없는 유형은 400(A004)이고 유형은 그대로다")
		void rejectsUnknownType() {
			long id = accommodation("DRAFT");

			assertRejected(() -> update(id, patch().type("NO_SUCH")), ErrorType.ACCOMMODATION_INVALID_TYPE);

			assertThat(jdbc.queryForObject("SELECT type FROM accommodation WHERE id = ?", String.class, id))
				.isEqualTo("HOUSE");
		}

		@Test
		@DisplayName("인원 정책만 바꿔도 바뀐 수정으로 보고 이력을 남기며, 정책이 없던 초안에는 새 정책을 연결한다")
		void recordsPolicyOnlyChange() {
			long id = accommodation("DRAFT");
			int histories = histories(id);
			long draft = service.createAccommodation(host);
			int draftHistories = histories(draft);

			service.updateAccommodation(id, new AccommodationUpdate(patch().build(), null, null,
				new NewOccupancyPolicy(4, 1, 0)), host);
			service.updateAccommodation(draft, new AccommodationUpdate(patch().build(), null, null,
				new NewOccupancyPolicy(2, 0, 0)), host);

			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(histories(draft)).isEqualTo(draftHistories + 1);
			assertThat(jdbc.queryForObject("SELECT p.max_occupancy FROM accommodation a "
				+ "JOIN occupancy_policy p ON p.id = a.occupancy_policy_id WHERE a.id = ?", Integer.class, draft))
				.isEqualTo(2);
		}

		@Test
		@DisplayName("없는 편의시설 코드는 400(A007)이고 error.data에 그 항목의 위치를 담으며 편의시설은 그대로다")
		void namesTheUnknownAmenity() {
			long id = accommodation("DRAFT");
			insertAmenity(id, "WIFI", 1);

			assertRejected(() -> update(id, amenities(new NewAmenity("TV", 1), new NewAmenity("NO_SUCH", 1))),
				ErrorType.ACCOMMODATION_INVALID_AMENITY, "amenity_infos[1].name");

			assertThat(amenities(id)).containsExactly(Map.entry("WIFI", 1));
		}

		@Test
		@DisplayName("저장된 코드가 비활성이어도 그 목록을 다시 보내면 거절하고, 빼고 보내면 받는다")
		void rejectsResentInactiveAmenity() {
			long id = accommodation("DRAFT");
			insertAmenity(id, "RETIRED_SAUNA", 1);
			insertAmenity(id, "WIFI", 1);

			assertRejected(() -> update(id, amenities(new NewAmenity("RETIRED_SAUNA", 1), new NewAmenity("WIFI", 1))),
				ErrorType.ACCOMMODATION_INVALID_AMENITY, "amenity_infos[0].name");
			update(id, amenities(new NewAmenity("wifi", 1)));

			assertThat(amenities(id)).containsExactly(Map.entry("WIFI", 1));
		}

		@Test
		@DisplayName("좌표를 찾는 사이 보낸 편의시설 코드가 비활성화되면 숙소 행을 잠근 뒤 다시 검사해 400(A007)이고 숙소는 그대로다")
		void rechecksAmenityCodesAfterLockingTheRow() {
			long id = accommodation("DRAFT");
			insertAmenity(id, "WIFI", 1);
			commonCodeAdminService.create(CommonCodeGroups.AMENITY_TYPE,
				new NewCommonCode("RECHECK_SAUNA", "사우나", null, 0, true));
			deactivateWhileGeocoding(CommonCodeGroups.AMENITY_TYPE, "RECHECK_SAUNA");

			assertRejected(() -> update(id, new AccommodationUpdate(patch().build(),
				new NewAddress("10001", "US", null, "New York", null, "5th Ave", null),
				List.of(new NewAmenity("WIFI", 1), new NewAmenity("RECHECK_SAUNA", 1)), null)),
				ErrorType.ACCOMMODATION_INVALID_AMENITY, "amenity_infos[1].name");

			assertDeactivatedWhileGeocoding(CommonCodeGroups.AMENITY_TYPE, "RECHECK_SAUNA");
			assertThat(amenities(id)).containsExactly(Map.entry("WIFI", 1));
			assertThat(street(id)).isEqualTo("양화로");
		}

		@Test
		@DisplayName("좌표를 찾는 사이 보낸 유형 코드가 비활성화되면 숙소 행을 잠근 뒤 다시 검사해 400(A004)이고 숙소는 그대로다")
		void rechecksTypeCodeAfterLockingTheRow() {
			long id = accommodation("DRAFT");
			commonCodeAdminService.create(CommonCodeGroups.ACCOMMODATION_TYPE,
				new NewCommonCode("RECHECK_TYPE", "재검사 유형", null, 0, true));
			deactivateWhileGeocoding(CommonCodeGroups.ACCOMMODATION_TYPE, "RECHECK_TYPE");

			assertRejected(() -> update(id, new AccommodationUpdate(patch().type("recheck_type").build(),
				new NewAddress("10001", "US", null, "New York", null, "5th Ave", null), null, null)),
				ErrorType.ACCOMMODATION_INVALID_TYPE);

			assertDeactivatedWhileGeocoding(CommonCodeGroups.ACCOMMODATION_TYPE, "RECHECK_TYPE");
			assertThat(jdbc.queryForObject("SELECT type FROM accommodation WHERE id = ?", String.class, id))
				.isEqualTo("HOUSE");
			assertThat(street(id)).isEqualTo("양화로");
		}

		@Test
		@DisplayName("잠그기 전 다른 요청이 주소를 바꿔 잠근 뒤 좌표를 다시 찾는 사이 편의시설 코드가 비활성화되면 그 뒤 재검사가 400(A007)이고 숙소는 그대로다")
		void rechecksAmenityCodesAfterResolvingUnderLock() {
			long id = accommodation("PUBLISHED");
			commonCodeAdminService.create(CommonCodeGroups.AMENITY_TYPE,
				new NewCommonCode("RELOCK_SAUNA", "잠금 안 사우나", null, 0, true));
			NewAddress newYork = new NewAddress("10001", "US", null, "New York", null, "5th Ave", null);
			AtomicBoolean interleaved = new AtomicBoolean();
			willAnswer(invocation -> {
				if (interleaved.compareAndSet(false, true)) {
					given(geocoding.getCoordinates(anyString())).willReturn(NEW_YORK_POINT);
					CompletableFuture.runAsync(() -> update(id, address(newYork))).get(20, TimeUnit.SECONDS);
					deactivateWhileGeocoding(CommonCodeGroups.AMENITY_TYPE, "RELOCK_SAUNA");
				}
				return invocation.callRealMethod();
			}).given(AopTestUtils.<AccommodationReader>getTargetObject(accommodationReader))
				.readOwnedForUpdate(any(), any());

			assertRejected(() -> update(id, new AccommodationUpdate(patch().build(), SEOUL_ADDRESS,
				List.of(new NewAmenity("RELOCK_SAUNA", 1)), null)),
				ErrorType.ACCOMMODATION_INVALID_AMENITY, "amenity_infos[0].name");

			then(geocoding).should(times(2)).getCoordinates(anyString());
			assertThat(jdbc.queryForObject("SELECT is_active FROM common_code WHERE group_code = ? AND code = ?",
				Boolean.class, CommonCodeGroups.AMENITY_TYPE, "RELOCK_SAUNA")).isFalse();
			assertThat(amenities(id)).doesNotContainKey("RELOCK_SAUNA");
			assertThat(street(id)).isEqualTo("5th Ave");
		}

		@ParameterizedTest
		@ValueSource(strings = {"CODE", "GROUP"})
		@DisplayName("재검사가 그룹·코드 행을 공유 잠금으로 읽어 저장과 겹친 관리자의 코드·그룹 비활성화는 숙소 커밋을 기다리고, 숙소에는 비활성화 전에 확인한 코드가 남는다")
		void deactivationWaitsForTheSaveThatCheckedTheCode(String target) throws Exception {
			long id = accommodation("PUBLISHED");
			String code = "SHARED_" + target;
			commonCodeAdminService.create(CommonCodeGroups.AMENITY_TYPE,
				new NewCommonCode(code, "공유 잠금 편의시설", null, 0, true));
			Runnable deactivate = target.equals("GROUP")
				? () -> commonCodeAdminService.updateGroup(CommonCodeGroups.AMENITY_TYPE,
					new CommonCodeGroupPatch(null, null, false))
				: () -> commonCodeAdminService.update(CommonCodeGroups.AMENITY_TYPE, code,
					new CommonCodePatch(null, null, null, false));
			AtomicReference<CompletableFuture<Void>> deactivation = new AtomicReference<>();
			willAnswer(invocation -> {
				deactivation.set(CompletableFuture.runAsync(deactivate));
				await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				assertThat(deactivation.get()).isNotDone();
				return invocation.callRealMethod();
			}).given(
				AopTestUtils.<AccommodationDetailCacheInvalidationPublisher>getTargetObject(cacheInvalidationPublisher))
				.publish(any(), any());

			try {
				update(id, amenities(new NewAmenity(code, 2)));
				deactivation.get().get(20, TimeUnit.SECONDS);

				assertThat(amenities(id)).containsExactly(Map.entry(code, 2));
				assertThat(target.equals("GROUP")
					? jdbc.queryForObject("SELECT is_active FROM common_code_group WHERE group_code = ?",
						Boolean.class, CommonCodeGroups.AMENITY_TYPE)
					: jdbc.queryForObject("SELECT is_active FROM common_code WHERE group_code = ? AND code = ?",
						Boolean.class, CommonCodeGroups.AMENITY_TYPE, code))
					.isFalse();
			} finally {
				// 같은 클래스의 뒤 테스트가 쓰는 편의시설 그룹을 다시 활성화
				commonCodeAdminService.updateGroup(CommonCodeGroups.AMENITY_TYPE,
					new CommonCodeGroupPatch(null, null, true));
			}
		}

		/**
		 * 좌표 조회 중 다른 관리자가 코드를 비활성화해 커밋
		 * 잠금 안 좌표 조회에서도 숙소 트랜잭션과 따로 커밋되도록 다른 스레드에서 실행
		 */
		private void deactivateWhileGeocoding(String groupCode, String code) {
			given(geocoding.getCoordinates(anyString())).willAnswer(invocation -> {
				CompletableFuture.runAsync(() -> commonCodeAdminService.update(groupCode, code,
					new CommonCodePatch(null, null, null, false))).get(20, TimeUnit.SECONDS);
				return NEW_YORK_POINT;
			});
		}

		/** 잠금 밖 첫 검사는 통과하고 좌표 조회 중 비활성화가 실제로 커밋됐음을 단언 */
		private void assertDeactivatedWhileGeocoding(String groupCode, String code) {
			then(geocoding).should().getCoordinates(anyString());
			assertThat(jdbc.queryForObject("SELECT is_active FROM common_code WHERE group_code = ? AND code = ?",
				Boolean.class, groupCode, code)).isFalse();
		}

		@Test
		@DisplayName("저장된 유형·편의시설 코드가 비활성이 된 숙소도 그 필드를 보내지 않은 수정과 게시는 성공한다")
		void keepsStoredInactiveCodes() {
			long id = accommodation("UNPUBLISHED");
			insertImages(id, 1);
			jdbc.update("UPDATE accommodation SET type = 'RETIRED_TYPE' WHERE id = ?", id);
			insertAmenity(id, "RETIRED_SAUNA", 1);

			update(id, patch().name("새 이름"));
			service.publishAccommodation(id, host);

			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertThat(jdbc.queryForObject("SELECT type FROM accommodation WHERE id = ?", String.class, id))
				.isEqualTo("RETIRED_TYPE");
			assertThat(amenities(id)).containsExactly(Map.entry("RETIRED_SAUNA", 1));
		}

		@Test
		@DisplayName("주소를 바꾸면 좌표와 시간대를 계산해 함께 저장하고, 생략한 선택 항목은 비운다")
		void replacesTheWholeAddress() {
			long id = accommodation("DRAFT");
			given(geocoding.getCoordinates(anyString())).willReturn(NEW_YORK_POINT);

			update(id, address(new NewAddress("10001", "US", null, "New York", null, "5th Ave", null)));

			assertThat(
				jdbc.queryForMap("SELECT ad.country, ad.state, ad.city, ad.district, ad.latitude, a.time_zone_id "
					+ "FROM accommodation a JOIN address ad ON ad.id = a.address_id WHERE a.id = ?", id))
				.containsEntry("country", "US")
				.containsEntry("state", null)
				.containsEntry("district", null)
				.containsEntry("latitude", 40.7128)
				.containsEntry("time_zone_id", "America/New_York");
		}

		@Test
		@DisplayName("인원 정책을 보내면 같은 정책 행의 세 값을 모두 바꾸고, 빈 편의시설 목록은 모두 지운다")
		void replacesPolicyAndClearsAmenities() {
			long id = accommodation("DRAFT");
			insertAmenity(id, "WIFI", 1);
			long policy = jdbc.queryForObject("SELECT occupancy_policy_id FROM accommodation WHERE id = ?", Long.class,
				id);

			service.updateAccommodation(id, new AccommodationUpdate(patch().build(), null, List.of(),
				new NewOccupancyPolicy(2, 1, 1)), host);

			assertThat(jdbc.queryForMap("SELECT p.max_occupancy, p.infant_occupancy, p.pet_occupancy "
				+ "FROM accommodation a JOIN occupancy_policy p ON p.id = a.occupancy_policy_id WHERE a.id = ?", id))
				.containsEntry("max_occupancy", 2).containsEntry("infant_occupancy", 1)
				.containsEntry("pet_occupancy", 1);
			assertThat(
				jdbc.queryForObject("SELECT occupancy_policy_id FROM accommodation WHERE id = ?", Long.class, id))
				.isEqualTo(policy);
			assertThat(amenities(id)).isEmpty();
		}

		@Test
		@DisplayName("게시 숙소의 시간대가 바뀌면 새 시간대의 현지 날짜로 재고를 준비한다")
		void seedsInventoryOfTheNewTimeZone() {
			long id = accommodation("PUBLISHED");
			given(geocoding.getCoordinates(anyString())).willReturn(NEW_YORK_POINT);

			update(id, address(new NewAddress("10001", "US", null, "New York", null, "5th Ave", null)));

			// 서울 2030-01-10 10:00은 뉴욕 2030-01-09 20:00, 뉴욕의 오늘이 재고에 있어야 함
			assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_inventory_day "
				+ "WHERE accommodation_id = ? AND stay_date = '2030-01-09'", Integer.class, id)).isOne();
		}

		@ParameterizedTest(name = "{0}")
		@MethodSource("searchDocumentChanges")
		@DisplayName("게시 숙소의 검색 문서에 들어가는 값을 바꾸면 이력 한 건과 검색 갱신·상세 캐시 비우기를 같은 트랜잭션에 남긴다")
		void recordsChangeOfPublishedAccommodation(String change, AccommodationUpdate update) {
			long id = accommodation("PUBLISHED");
			int histories = histories(id);

			update(id, update);

			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isOne();
		}

		static Stream<Arguments> searchDocumentChanges() {
			return Stream.of(
				Arguments.of("요금", new AccommodationUpdate(patch().price(200_000L).build(), null, null, null)),
				Arguments.of("주소", address(new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1", null))),
				Arguments.of("인원 정책",
					new AccommodationUpdate(patch().build(), null, null, new NewOccupancyPolicy(6, 0, 0))),
				Arguments.of("편의시설 코드", amenities(new NewAmenity("KITCHEN", 1))),
				Arguments.of("체크인 시간", new AccommodationUpdate(patch().checkIn(16, 0).build(), null, null, null)));
		}

		@Test
		@DisplayName("게시 숙소의 체크아웃 시간만 바꾸면 이력과 상세 캐시 비우기만 남기고 검색 갱신은 남기지 않는다")
		void skipsSearchRefreshForCheckOutTimeOnlyChange() {
			long id = accommodation("PUBLISHED");
			int histories = histories(id);

			update(id, patch().checkOut(10, 0));

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(10, 0));
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isOne();
		}

		@Test
		@DisplayName("시간대가 바뀐 게시 숙소의 재고 준비가 실패하면 수정도 실패하고 주소·시간대·재고·이력·이벤트가 요청 전과 같다")
		void rollsBackTimeZoneChangeWhenSeedingFails() {
			long id = accommodation("PUBLISHED");
			int histories = histories(id);
			int inventoryDays = inventoryDays(id);
			given(geocoding.getCoordinates(anyString())).willReturn(NEW_YORK_POINT);
			AtomicReference<Integer> seeded = failAfterSeeding(id);

			assertThatThrownBy(() -> update(id, address(new NewAddress("10001", "US", null, "New York", null, "5th Ave",
				null)))).hasMessage(SEEDING_FAILURE);

			assertThat(seeded.get()).isGreaterThan(inventoryDays);
			assertThat(street(id)).isEqualTo("양화로");
			assertThat(timeZone(id)).isEqualTo("Asia/Seoul");
			assertThat(inventoryDays(id)).isEqualTo(inventoryDays);
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}

		@Test
		@DisplayName("게시 숙소 수정의 마지막 이벤트 기록이 실패하면 값·이력과 먼저 남긴 두 이벤트까지 모두 되돌린다")
		void rollsBackEverythingWhenEventRecordingFails() {
			long id = accommodation("PUBLISHED");
			int histories = histories(id);
			willAnswer(invocation -> {
				invocation.callRealMethod();
				throw new IllegalStateException("injected event failure");
			}).given(
				AopTestUtils.<AccommodationDetailCacheInvalidationPublisher>getTargetObject(cacheInvalidationPublisher))
				.publish(any(), any());

			assertThatThrownBy(() -> update(id, patch().price(200_000L))).hasMessage("injected event failure");

			assertThat(price(id)).isEqualTo(100_000L);
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "UNPUBLISHED"})
		@DisplayName("게시되지 않은 숙소의 수정은 이력을 남기지만 검색 갱신과 상세 캐시 비우기는 남기지 않는다")
		void skipsEventsWhenNotPublished(String status) {
			long id = accommodation(status);
			int histories = histories(id);

			update(id, patch().price(200_000L));

			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}

		@Test
		@DisplayName("바뀐 값이 없는 수정은 성공하고 이력·검색 갱신·상세 캐시 비우기를 남기지 않으며 좌표도 다시 찾지 않는다")
		void ignoresUnchangedUpdate() {
			long id = accommodation("PUBLISHED");
			insertAmenity(id, "WIFI", 1);
			int histories = histories(id);

			update(id, patch());
			service.updateAccommodation(id, new AccommodationUpdate(
				patch().name("이름").price(100_000L).currency("KRW").type("house").checkIn(15, 0).checkOut(11, 0)
					.build(),
				SEOUL_ADDRESS, List.of(new NewAmenity("wifi", 1)), new NewOccupancyPolicy(4, 0, 0)), host);

			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
			then(geocoding).should(never()).getCoordinates(anyString());
		}

		@Test
		@DisplayName("게시 숙소의 편의시설 개수만 바꾸면 이력과 상세 캐시 비우기만 남기고 검색 갱신은 남기지 않는다")
		void recordsAmenityCountOnlyChange() {
			long id = accommodation("PUBLISHED");
			insertAmenity(id, "WIFI", 1);
			int histories = histories(id);

			update(id, amenities(new NewAmenity("WIFI", 2)));

			assertThat(amenities(id)).containsExactly(Map.entry("WIFI", 2));
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isOne();
		}
	}

	@Nested
	@DisplayName("예약이 있는 숙소의 시간·지역 변경")
	class ReservationGuardTest {

		@ParameterizedTest
		@ValueSource(strings = {"CONFIRMED", "CANCELLATION_PENDING", "CANCELLATION_FAILED", "PAYMENT_PROCESSING",
			"PAYMENT_PENDING"})
		@DisplayName("체크아웃 전 유효 예약이나 만료 전 HOLD가 있으면 체크인 시간 변경을 409(A011)로 거절한다")
		void rejectsTimeChange(String reservationStatus) {
			long id = accommodation("PUBLISHED");
			reservation(id, reservationStatus, TOMORROW_CHECK_OUT, NOW.plus(Duration.ofMinutes(10)));

			assertRejected(() -> update(id, patch().checkIn(18, 0)),
				ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(11, 0));
		}

		@ParameterizedTest(name = "{0}, 결제가 {1} 멈춤")
		@CsvSource({"삭제, 상태 변경 뒤", "삭제, 잠금 직후", "체크인 시간 변경, 상태 변경 뒤", "체크인 시간 변경, 잠금 직후"})
		@DisplayName("만료 직전에 결제를 시작한 HOLD가 커밋 전이면 만료 뒤의 삭제·시간 변경은 그 결제를 기다린 뒤 거절된다")
		void waitsForPaymentEntryOfExpiringHold(String change, String pausePoint) throws Exception {
			long id = accommodation("PUBLISHED");
			long reservationId = reservation(id, "PAYMENT_PENDING", TOMORROW_CHECK_OUT,
				NOW.plus(Duration.ofSeconds(1)));
			AtomicBoolean entered = new AtomicBoolean();
			AtomicBoolean commit = new AtomicBoolean();
			// 결제 진입처럼 만료 전에 예약 행을 잠그고 PAYMENT_PROCESSING으로 바꿈, 잠금 직후나 상태 변경 뒤 커밋 전에 대기
			CompletableFuture<Void> payment = CompletableFuture
				.runAsync(() -> new TransactionTemplate(transactionManager)
					.executeWithoutResult(transaction -> {
						jdbc.queryForObject("SELECT id FROM reservation WHERE id = ? FOR UPDATE", Long.class,
							reservationId);
						boolean pauseAfterLock = "잠금 직후".equals(pausePoint);
						if (!pauseAfterLock) {
							jdbc.update("UPDATE reservation SET status = 'PAYMENT_PROCESSING' WHERE id = ?",
								reservationId);
						}
						entered.set(true);
						await().atMost(Duration.ofSeconds(20)).untilTrue(commit);
						if (pauseAfterLock) {
							jdbc.update("UPDATE reservation SET status = 'PAYMENT_PROCESSING' WHERE id = ?",
								reservationId);
						}
					}));
			await().atMost(Duration.ofSeconds(10)).untilTrue(entered);
			at(NOW.plus(Duration.ofSeconds(2)));
			Callable<String> action = "삭제".equals(change)
				? () -> {
					service.deleteAccommodation(id, host);
					return OK;
				}
				: () -> update(id, patch().checkIn(18, 0));

			CompletableFuture<String> outcome = CompletableFuture.supplyAsync(() -> outcome(action));
			await().atMost(Duration.ofSeconds(10)).until(() -> outcome.isDone() || SharedContainers.hasLockWaits());
			commit.set(true);
			payment.get(20, TimeUnit.SECONDS);

			assertThat(outcome.get(20, TimeUnit.SECONDS)).isEqualTo("삭제".equals(change) ? "A010" : "A011");
			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(11, 0));
		}

		@Test
		@DisplayName("끝난 예약, 취소·만료된 예약, 만료된 HOLD는 시간 변경을 막지 않는다")
		void allowsTimeChangeAfterFinishedReservations() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofDays(3)));
			reservation(id, "CANCELLED", TOMORROW_CHECK_OUT, NOW.minus(Duration.ofDays(3)));
			reservation(id, "EXPIRED", TOMORROW_CHECK_OUT, NOW.minus(Duration.ofDays(3)));
			reservation(id, "PAYMENT_PENDING", TOMORROW_CHECK_OUT, NOW.minus(Duration.ofSeconds(1)));

			update(id, patch().checkIn(18, 0));

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(18, 0), LocalTime.of(11, 0));
		}

		@Test
		@DisplayName("예약이 있어도 지금과 같은 시간을 보낸 수정은 성공한다")
		void allowsSameTimes() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", TOMORROW_CHECK_OUT, NOW);

			update(id, patch().name("B").checkIn(15, 0).checkOut(11, 0));

			assertThat(name(id)).isEqualTo("B");
		}

		@Test
		@DisplayName("오늘 체크아웃할 손님이 있으면 체크아웃 시각 전에는 409(A011), 그 시각부터는 바꿀 수 있다")
		void allowsTimeChangeFromTheCheckOutInstant() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", TODAY_CHECK_OUT, NOW);

			at(TODAY_CHECK_OUT.minusSeconds(1));
			assertRejected(() -> update(id, patch().checkOut(10, 0)),
				ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);
			at(TODAY_CHECK_OUT);
			update(id, patch().checkOut(10, 0));

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(15, 0), LocalTime.of(10, 0));
		}

		@Test
		@DisplayName("예약이 있어도 나라·주·도시와 시간대가 그대로면 주소를 바꿀 수 있다")
		void allowsAddressCorrectionInTheSameCity() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", TOMORROW_CHECK_OUT, NOW);

			update(id, address(new NewAddress("04001", "대한민국", "서울특별시", "서울", "마포구", "새 길 1", "101호")));

			assertThat(street(id)).isEqualTo("새 길 1");
		}

		@Test
		@DisplayName("예약이 있으면 도시가 다르거나, 비어 있던 주를 채우거나, 시간대가 달라지는 주소를 409(A011)로 거절하고 주소를 그대로 둔다")
		void rejectsRegionOrTimeZoneChange() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", TOMORROW_CHECK_OUT, NOW);

			assertRejected(() -> update(id, address(new NewAddress("48000", "대한민국", "부산광역시", "부산", null, "해운대로",
				null))), ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);
			given(geocoding.getCoordinates(anyString())).willReturn(NEW_YORK_POINT);
			assertRejected(() -> update(id, address(new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1",
				null))), ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);
			given(geocoding.getCoordinates(anyString())).willReturn(SEOUL_POINT);
			jdbc.update(
				"UPDATE address SET state = NULL WHERE id = (SELECT address_id FROM accommodation WHERE id = ?)",
				id);
			assertRejected(() -> update(id, address(SEOUL_ADDRESS)),
				ErrorType.ACCOMMODATION_SCHEDULE_CHANGE_BLOCKED_BY_RESERVATION);

			assertThat(street(id)).isEqualTo("양화로");
			assertThat(timeZone(id)).isEqualTo("Asia/Seoul");
		}
	}

	@Nested
	@DisplayName("주소의 좌표 찾기")
	class LocationTest {

		@Test
		@DisplayName("좌표를 찾지 못하거나 시간대를 구하지 못하면 400(A008)이고 주소·좌표·시간대를 그대로 둔다")
		void rejectsUnresolvableAddress() {
			long id = accommodation("PUBLISHED");
			NewAddress other = new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1", null);

			given(geocoding.getCoordinates(anyString())).willReturn(new GeocodeResult.NotFound());
			assertRejected(() -> update(id, address(other)), ErrorType.ACCOMMODATION_LOCATION_RESOLUTION_FAILED);
			given(geocoding.getCoordinates(anyString())).willReturn(SEOUL_POINT);
			willAnswer(invocation -> Optional.empty()).given(timeZoneResolver).resolve(anyDouble(), anyDouble());
			assertRejected(() -> update(id, address(other)), ErrorType.ACCOMMODATION_LOCATION_RESOLUTION_FAILED);

			assertThat(street(id)).isEqualTo("양화로");
			assertThat(timeZone(id)).isEqualTo("Asia/Seoul");
			assertThat(status(id)).isEqualTo("PUBLISHED");
		}

		@Test
		@DisplayName("주소가 같아도 저장된 시간대가 없으면 좌표를 다시 찾아 시간대를 채운다")
		void resolvesMissingTimeZoneOfTheSameAddress() {
			long id = accommodation("DRAFT");
			jdbc.update("UPDATE accommodation SET time_zone_id = NULL WHERE id = ?", id);

			update(id, address(SEOUL_ADDRESS));

			assertThat(timeZone(id)).isEqualTo("Asia/Seoul");
			then(geocoding).should().getCoordinates(anyString());
		}

		@Test
		@DisplayName("좌표 변환 서비스를 쓸 수 없으면 503(A014)이고 주소·좌표·시간대를 그대로 둔다")
		void rejectsWhenGeocodingIsUnavailable() {
			long id = accommodation("PUBLISHED");
			given(geocoding.getCoordinates(anyString())).willReturn(new GeocodeResult.Unavailable());

			assertRejected(() -> update(id, address(new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1",
				null))), ErrorType.ACCOMMODATION_LOCATION_SERVICE_UNAVAILABLE);

			assertThat(street(id)).isEqualTo("양화로");
			assertThat(timeZone(id)).isEqualTo("Asia/Seoul");
		}

		@Test
		@DisplayName("좌표 변환 서비스를 쓸 수 없는 사이에 숙소가 삭제되면 잠근 뒤 확인해 404(A001)이다")
		void reportsDeletionConfirmedWhileGeocodingFailed() {
			long id = accommodation("PUBLISHED");
			given(geocoding.getCoordinates(anyString())).willAnswer(invocation -> {
				CompletableFuture.runAsync(() -> service.deleteAccommodation(id, host)).get(20, TimeUnit.SECONDS);
				return new GeocodeResult.Unavailable();
			});

			assertRejected(() -> update(id, address(new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1",
				null))), ErrorType.ACCOMMODATION_NOT_FOUND);

			assertThat(status(id)).isEqualTo("DELETED");
		}

		@Test
		@DisplayName("좌표를 찾지 못한 사이에 다른 요청이 같은 주소를 저장했으면 저장된 좌표를 두고 나머지 값을 바꾼다")
		void keepsAddressSavedWhileGeocodingFailed() {
			long id = accommodation("PUBLISHED");
			NewAddress newYork = new NewAddress("10001", "US", null, "New York", null, "5th Ave", null);
			AtomicBoolean interleaved = new AtomicBoolean();
			given(geocoding.getCoordinates(anyString())).willAnswer(invocation -> {
				if (interleaved.compareAndSet(false, true)) {
					CompletableFuture.runAsync(() -> update(id, address(newYork))).get(20, TimeUnit.SECONDS);
					return new GeocodeResult.Unavailable();
				}
				return NEW_YORK_POINT;
			});

			update(id, new AccommodationUpdate(patch().name("새 이름").build(), newYork, null, null));

			assertThat(name(id)).isEqualTo("새 이름");
			assertThat(timeZone(id)).isEqualTo("America/New_York");
			then(geocoding).should(times(2)).getCoordinates(anyString());
		}

		@Test
		@DisplayName("좌표를 찾는 동안에는 트랜잭션이 없고 숙소 행을 잠그지 않아 체크아웃의 공유 잠금이 바로 잡힌다")
		void geocodesOutsideTransactionAndLock() {
			long id = accommodation("PUBLISHED");
			List<String> seen = new ArrayList<>();
			given(geocoding.getCoordinates(anyString())).willAnswer(invocation -> {
				seen.add(TransactionSynchronizationManager.isActualTransactionActive() ? "트랜잭션 있음" : "트랜잭션 없음");
				seen.add(CompletableFuture.supplyAsync(() -> lockForShareWithoutWaiting(id) ? "잠금 잡힘" : "잠금 실패")
					.get(10, TimeUnit.SECONDS));
				return SEOUL_POINT;
			});

			update(id, address(new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1", null)));

			assertThat(seen).containsExactly("트랜잭션 없음", "잠금 잡힘");
			assertThat(street(id)).isEqualTo("새 길 1");
		}

		@Test
		@DisplayName("좌표가 필요 없다고 본 사이에 다른 요청이 주소를 바꾸면 잠근 뒤 다시 찾아 보낸 주소와 그 좌표로 저장한다")
		void resolvesUnderLockWhenAnotherRequestChangedTheAddress() {
			long id = accommodation("PUBLISHED");
			NewAddress newYork = new NewAddress("10001", "US", null, "New York", null, "5th Ave", null);
			AtomicBoolean interleaved = new AtomicBoolean();
			willAnswer(invocation -> {
				if (interleaved.compareAndSet(false, true)) {
					given(geocoding.getCoordinates(anyString())).willReturn(NEW_YORK_POINT);
					CompletableFuture.runAsync(() -> update(id, address(newYork))).get(20, TimeUnit.SECONDS);
					given(geocoding.getCoordinates(anyString())).willReturn(SEOUL_POINT);
				}
				return invocation.callRealMethod();
			}).given(AopTestUtils.<AccommodationReader>getTargetObject(accommodationReader))
				.readOwnedForUpdate(any(), any());

			update(id, address(SEOUL_ADDRESS));

			assertThat(jdbc.queryForMap("SELECT ad.city, ad.latitude, a.time_zone_id FROM accommodation a "
				+ "JOIN address ad ON ad.id = a.address_id WHERE a.id = ?", id))
				.containsEntry("city", "서울").containsEntry("latitude", 37.5665)
				.containsEntry("time_zone_id", "Asia/Seoul");
			then(geocoding).should(times(2)).getCoordinates(anyString());
		}
	}

	@Nested
	@DisplayName("게시")
	class PublishTest {

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "UNPUBLISHED"})
		@DisplayName("요건과 이미지를 갖춘 숙소를 PUBLISHED로 바꾸고 이력·검색 갱신·상세 캐시 비우기를 남기며 재고를 준비한다")
		void publishes(String status) {
			long id = accommodation(status);
			insertImages(id, 1);
			int histories = histories(id);

			service.publishAccommodation(id, host);

			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isOne();
			assertThat(inventoryDays(id)).isPositive();
		}

		@Test
		@DisplayName("재고를 넣은 뒤 재고 준비가 실패하면 게시도 실패하고 상태·재고·이력·이벤트가 요청 전과 같다")
		void rollsBackPublishingWhenSeedingFails() {
			long id = accommodation("DRAFT");
			insertImages(id, 1);
			int histories = histories(id);
			AtomicReference<Integer> seeded = failAfterSeeding(id);

			assertThatThrownBy(() -> service.publishAccommodation(id, host)).hasMessage(SEEDING_FAILURE);

			assertThat(seeded.get()).isPositive();
			assertThat(status(id)).isEqualTo("DRAFT");
			assertThat(inventoryDays(id)).isZero();
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}

		@Test
		@DisplayName("이미 게시된 숙소의 재게시는 요건을 다시 보고 200이며, 빠진 재고만 채우고 이력과 이벤트는 남기지 않는다")
		void republishesWithoutRecording() {
			long id = accommodation("PUBLISHED");
			insertImages(id, 1);
			int histories = histories(id);

			service.publishAccommodation(id, host);

			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
			assertThat(inventoryDays(id)).isPositive();

			// 게시 제약은 NULL만 막으므로 빈 이름으로 요건 재검사 확인
			jdbc.update("UPDATE accommodation SET name = ' ' WHERE id = ?", id);
			assertRejected(() -> service.publishAccommodation(id, host), ErrorType.PUBLISHING_VALIDATION_FAILED);
		}
	}

	@Nested
	@DisplayName("게시 중단")
	class UnpublishTest {

		@Test
		@DisplayName("게시 숙소를 UNPUBLISHED로 바꾸고 이력·검색 갱신·상세 캐시 비우기를 남기며 기존 예약은 그대로다")
		void unpublishes() {
			long id = accommodation("PUBLISHED");
			long reservation = reservation(id, "CONFIRMED", TOMORROW_CHECK_OUT, NOW);
			int histories = histories(id);

			service.unpublishAccommodation(id, host);

			assertThat(status(id)).isEqualTo("UNPUBLISHED");
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isOne();
			assertThat(jdbc.queryForObject("SELECT status FROM reservation WHERE id = ?", String.class, reservation))
				.isEqualTo("CONFIRMED");
		}

		@Test
		@DisplayName("초안의 게시 중단은 400(A003)이고 DRAFT 그대로다")
		void rejectsDraft() {
			long id = accommodation("DRAFT");

			assertRejected(() -> service.unpublishAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_PUBLISHED);

			assertThat(status(id)).isEqualTo("DRAFT");
		}

		@Test
		@DisplayName("이미 게시 중단한 숙소의 게시 중단은 200이고 이력과 이벤트를 남기지 않는다")
		void ignoresUnpublishedAccommodation() {
			long id = accommodation("UNPUBLISHED");
			int histories = histories(id);

			service.unpublishAccommodation(id, host);

			assertThat(status(id)).isEqualTo("UNPUBLISHED");
			assertThat(histories(id)).isEqualTo(histories);
			assertThat(searchEvents(id)).isZero();
			assertThat(cacheEvents(id)).isZero();
		}
	}

	@Nested
	@DisplayName("삭제")
	class DeleteTest {

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "PUBLISHED", "UNPUBLISHED"})
		@DisplayName("예약이 없는 숙소는 행을 남기고 DELETED로 바꾸며 이력·검색 갱신·상세 캐시 비우기를 남긴다")
		void deletes(String status) {
			long id = accommodation(status);
			int histories = histories(id);

			service.deleteAccommodation(id, host);

			assertThat(status(id)).isEqualTo("DELETED");
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isOne();
		}

		@ParameterizedTest
		@ValueSource(strings = {"CONFIRMED", "CANCELLATION_PENDING", "CANCELLATION_FAILED", "PAYMENT_PROCESSING",
			"PAYMENT_PENDING"})
		@DisplayName("체크아웃 전 유효 예약이나 만료 전 HOLD가 있으면 409(A010)이고 숙소와 예약은 그대로다")
		void rejectsAccommodationWithReservations(String reservationStatus) {
			long id = accommodation("PUBLISHED");
			long reservation = reservation(id, reservationStatus, TOMORROW_CHECK_OUT, NOW.plus(Duration.ofMinutes(10)));

			assertRejected(() -> service.deleteAccommodation(id, host),
				ErrorType.ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION);

			assertThat(status(id)).isEqualTo("PUBLISHED");
			assertThat(jdbc.queryForObject("SELECT status FROM reservation WHERE id = ?", String.class, reservation))
				.isEqualTo(reservationStatus);
		}

		@Test
		@DisplayName("끝난 예약, 취소·만료된 예약, 만료된 HOLD는 삭제를 막지 않는다")
		void deletesAfterFinishedReservations() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", NOW.minus(Duration.ofDays(1)), NOW.minus(Duration.ofDays(3)));
			reservation(id, "CANCELLED", TOMORROW_CHECK_OUT, NOW.minus(Duration.ofDays(3)));
			reservation(id, "EXPIRED", TOMORROW_CHECK_OUT, NOW.minus(Duration.ofDays(3)));
			reservation(id, "PAYMENT_PENDING", TOMORROW_CHECK_OUT, NOW.minus(Duration.ofSeconds(1)));

			service.deleteAccommodation(id, host);

			assertThat(status(id)).isEqualTo("DELETED");
		}

		@Test
		@DisplayName("오늘 체크아웃할 손님이 있으면 체크아웃 시각 전에는 409(A010), 그 시각부터는 삭제한다")
		void deletesFromTheCheckOutInstant() {
			long id = accommodation("PUBLISHED");
			reservation(id, "CONFIRMED", TODAY_CHECK_OUT, NOW);

			at(TODAY_CHECK_OUT.minusSeconds(1));
			assertRejected(() -> service.deleteAccommodation(id, host),
				ErrorType.ACCOMMODATION_DELETION_BLOCKED_BY_RESERVATION);
			at(TODAY_CHECK_OUT);
			service.deleteAccommodation(id, host);

			assertThat(status(id)).isEqualTo("DELETED");
		}

		@Test
		@DisplayName("삭제한 숙소의 수정·게시·게시 중단·다시 삭제는 모두 404(A001)이고 DELETED 그대로다")
		void hidesDeletedAccommodation() {
			long id = accommodation("PUBLISHED");
			service.deleteAccommodation(id, host);

			assertRejected(() -> update(id, patch().name("되살림")), ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.publishAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.unpublishAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.deleteAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_FOUND);

			assertThat(status(id)).isEqualTo("DELETED");
		}
	}

	@Nested
	@DisplayName("다른 회원의 숙소")
	class OtherHostTest {

		@ParameterizedTest
		@ValueSource(strings = {"DRAFT", "UNPUBLISHED", "DELETED"})
		@DisplayName("상태와 관계없이 수정·게시·게시 중단·삭제가 모두 404(A001)이고 숙소는 그대로다")
		void hidesOtherHostsAccommodation(String status) {
			long id = accommodation(status, createMember());

			assertRejected(() -> update(id, patch().type("NO_SUCH")), ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.publishAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.unpublishAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_FOUND);
			assertRejected(() -> service.deleteAccommodation(id, host), ErrorType.ACCOMMODATION_NOT_FOUND);

			assertThat(status(id)).isEqualTo(status);
			then(geocoding).should(never()).getCoordinates(anyString());
		}
	}

	@Nested
	@DisplayName("같은 숙소의 겹친 변경")
	class OverlapTest {

		@Test
		@DisplayName("서로 다른 필드를 바꾸는 두 수정이 겹치면 두 변경이 모두 남는다")
		void keepsBothFieldChanges() throws Exception {
			long id = accommodation("PUBLISHED");

			assertThat(overlap(() -> update(id, patch().name("B")), () -> update(id, patch().price(200_000L))))
				.containsExactly(OK, OK);

			assertThat(name(id)).isEqualTo("B");
			assertThat(price(id)).isEqualTo(200_000L);
		}

		@Test
		@DisplayName("체크인만 바꾸는 수정과 체크아웃만 바꾸는 수정이 겹치면 뒤의 요청은 400(A012)이고 저장된 시간은 순서를 지킨다")
		void keepsTurnoverOrderOfOverlappingTimeChanges() throws Exception {
			long id = accommodation("PUBLISHED");

			assertThat(overlap(() -> update(id, patch().checkIn(12, 0)), () -> update(id, patch().checkOut(14, 0))))
				.containsExactly(OK, "A012");

			assertThat(turnoverTimes(id)).containsExactly(LocalTime.of(12, 0), LocalTime.of(11, 0));
		}

		@Test
		@DisplayName("서울과 뉴욕 주소 수정이 겹쳐도 주소·좌표·시간대는 나중에 확정된 한 요청의 것이다")
		void keepsOneRequestsLocation() throws Exception {
			long id = accommodation("DRAFT");
			NewAddress seoul = new NewAddress("04001", "대한민국", "서울특별시", "서울", null, "새 길 1", null);
			NewAddress newYork = new NewAddress("10001", "US", null, "New York", null, "5th Ave", null);
			CyclicBarrier bothGeocoding = new CyclicBarrier(2);
			given(geocoding.getCoordinates(anyString())).willAnswer(invocation -> {
				bothGeocoding.await(10, TimeUnit.SECONDS);
				return invocation.<String>getArgument(0).contains("New York") ? NEW_YORK_POINT : SEOUL_POINT;
			});

			assertThat(runConcurrently(List.of(() -> update(id, address(seoul)), () -> update(id, address(newYork)))))
				.containsOnly(OK);

			Map<String, Object> location = jdbc.queryForMap("SELECT ad.city, ad.latitude, a.time_zone_id "
				+ "FROM accommodation a JOIN address ad ON ad.id = a.address_id WHERE a.id = ?", id);
			assertThat(location).isIn(
				Map.of("city", "서울", "latitude", 37.5665, "time_zone_id", "Asia/Seoul"),
				Map.of("city", "New York", "latitude", 40.7128, "time_zone_id", "America/New_York"));
		}

		@Test
		@DisplayName("수정이 게시 중단·삭제와 겹쳐도 확정된 UNPUBLISHED·DELETED가 유지된다")
		void keepsUnpublishAndDeleteAgainstUpdate() throws Exception {
			long unpublished = accommodation("PUBLISHED");
			assertThat(overlap(() -> unpublish(unpublished), () -> update(unpublished, patch().name("B"))))
				.containsExactly(OK, OK);
			assertThat(status(unpublished)).isEqualTo("UNPUBLISHED");
			assertThat(name(unpublished)).isEqualTo("B");

			long deleted = accommodation("PUBLISHED");
			assertThat(overlap(() -> delete(deleted), () -> update(deleted, patch().name("B"))))
				.containsExactly(OK, "A001");
			assertThat(status(deleted)).isEqualTo("DELETED");
		}

		@Test
		@DisplayName("이름 수정과 게시가 겹치면 게시 요건은 먼저 확정된 쪽의 결과로 검사한다")
		void judgesPublishingAfterTheEarlierUpdate() throws Exception {
			long updateFirst = accommodation("DRAFT");
			insertImages(updateFirst, 1);
			jdbc.update("UPDATE accommodation SET name = NULL WHERE id = ?", updateFirst);
			assertThat(overlap(() -> update(updateFirst, patch().name("이름")), () -> publish(updateFirst)))
				.containsExactly(OK, OK);
			assertThat(status(updateFirst)).isEqualTo("PUBLISHED");

			long publishFirst = accommodation("DRAFT");
			insertImages(publishFirst, 1);
			jdbc.update("UPDATE accommodation SET name = NULL WHERE id = ?", publishFirst);
			assertThat(overlap(() -> publish(publishFirst), () -> update(publishFirst, patch().name("이름"))))
				.containsExactly("A009", OK);
			assertThat(status(publishFirst)).isEqualTo("DRAFT");
			assertThat(name(publishFirst)).isEqualTo("이름");
		}

		@Test
		@DisplayName("게시와 게시 중단·삭제가 겹치면 나중에 확정된 쪽의 상태가 되고, 삭제가 확정되면 게시되지 않는다")
		void ordersPublishAgainstUnpublishAndDelete() throws Exception {
			long publishFirst = accommodation("UNPUBLISHED");
			insertImages(publishFirst, 1);
			assertThat(overlap(() -> publish(publishFirst), () -> unpublish(publishFirst))).containsExactly(OK, OK);
			assertThat(status(publishFirst)).isEqualTo("UNPUBLISHED");

			long deleteFirst = accommodation("UNPUBLISHED");
			insertImages(deleteFirst, 1);
			assertThat(overlap(() -> delete(deleteFirst), () -> publish(deleteFirst))).containsExactly(OK, "A001");
			assertThat(status(deleteFirst)).isEqualTo("DELETED");
		}

		@Test
		@DisplayName("게시 중단과 삭제가 겹쳐도 최종 상태는 DELETED다")
		void endsDeletedWhenUnpublishMeetsDelete() throws Exception {
			long unpublishFirst = accommodation("PUBLISHED");
			assertThat(overlap(() -> unpublish(unpublishFirst), () -> delete(unpublishFirst))).containsExactly(OK, OK);
			assertThat(status(unpublishFirst)).isEqualTo("DELETED");

			long deleteFirst = accommodation("PUBLISHED");
			assertThat(overlap(() -> delete(deleteFirst), () -> unpublish(deleteFirst))).containsExactly(OK, "A001");
			assertThat(status(deleteFirst)).isEqualTo("DELETED");
		}

		@Test
		@DisplayName("게시 중단 둘이 동시에 오면 둘 다 200이고 상태 변경·이력·이벤트는 한 번만 남는다")
		void unpublishesOnceForTwoRequests() throws Exception {
			long id = accommodation("PUBLISHED");
			int histories = histories(id);

			assertThat(runConcurrently(List.of(() -> unpublish(id), () -> unpublish(id)))).containsOnly(OK);

			assertThat(status(id)).isEqualTo("UNPUBLISHED");
			assertThat(histories(id)).isEqualTo(histories + 1);
			assertThat(searchEvents(id)).isOne();
			assertThat(cacheEvents(id)).isOne();
		}

		@Test
		@DisplayName("같은 숙소의 삭제 둘이 동시에 오면 하나만 성공하고 다른 하나는 404(A001)이다")
		void deletesOnceForTwoRequests() throws Exception {
			long id = accommodation("PUBLISHED");

			assertThat(runConcurrently(List.of(() -> delete(id), () -> delete(id))))
				.containsExactlyInAnyOrder(OK, "A001");

			assertThat(status(id)).isEqualTo("DELETED");
		}

		/**
		 * first가 숙소 행을 잠근 직후 second를 다른 스레드에서 시작하고, second가 그 잠금을 기다리는 것을 본 뒤 first를 이어 감
		 * 두 결과를 [first, second] 순서로 반환, CoreException은 오류 코드로
		 */
		private List<String> overlap(Callable<String> first, Callable<String> second) throws Exception {
			AtomicBoolean started = new AtomicBoolean();
			AtomicReference<CompletableFuture<String>> later = new AtomicReference<>();
			willAnswer(invocation -> {
				Object locked = invocation.callRealMethod();
				if (started.compareAndSet(false, true)) {
					later.set(CompletableFuture.supplyAsync(() -> outcome(second)));
					await().atMost(Duration.ofSeconds(10)).until(SharedContainers::hasLockWaits);
				}
				return locked;
			}).given(AopTestUtils.<AccommodationReader>getTargetObject(accommodationReader))
				.readOwnedForUpdate(any(), any());

			String firstOutcome = outcome(first);
			return List.of(firstOutcome, later.get().get(20, TimeUnit.SECONDS));
		}

		private String publish(long id) {
			service.publishAccommodation(id, host);
			return OK;
		}

		private String unpublish(long id) {
			service.unpublishAccommodation(id, host);
			return OK;
		}

		private String delete(long id) {
			service.deleteAccommodation(id, host);
			return OK;
		}
	}

	private String update(long id, PatchBuilder patch) {
		service.updateAccommodation(id, new AccommodationUpdate(patch.build(), null, null, null), host);
		return OK;
	}

	private String update(long id, AccommodationUpdate update) {
		service.updateAccommodation(id, update, host);
		return OK;
	}

	private static AccommodationUpdate address(NewAddress address) {
		return new AccommodationUpdate(patch().build(), address, null, null);
	}

	private static AccommodationUpdate amenities(NewAmenity... amenities) {
		return new AccommodationUpdate(patch().build(), null, List.of(amenities), null);
	}

	private static PatchBuilder patch() {
		return new PatchBuilder();
	}

	/** 숙소 기본 정보 부분 수정을 읽기 쉽게 만드는 테스트 도우미 */
	private static final class PatchBuilder {

		private String name;
		private Long price;
		private String currency;
		private String type;
		private LocalTime checkIn;
		private LocalTime checkOut;

		PatchBuilder name(String value) {
			name = value;
			return this;
		}

		PatchBuilder price(Long value) {
			price = value;
			return this;
		}

		PatchBuilder currency(String value) {
			currency = value;
			return this;
		}

		PatchBuilder type(String value) {
			type = value;
			return this;
		}

		PatchBuilder checkIn(int hour, int minute) {
			checkIn = LocalTime.of(hour, minute);
			return this;
		}

		PatchBuilder checkOut(int hour, int minute) {
			checkOut = LocalTime.of(hour, minute);
			return this;
		}

		AccommodationPatch build() {
			return new AccommodationPatch(name, null, price, currency, type, checkIn, checkOut);
		}
	}

	/** 재고를 실제로 넣은 직후 실패하게 하고, 실패 직전 같은 트랜잭션에서 본 재고 일수를 담아 반환 */
	private AtomicReference<Integer> failAfterSeeding(long id) {
		AtomicReference<Integer> seeded = new AtomicReference<>();
		willAnswer(invocation -> {
			invocation.callRealMethod();
			seeded.set(inventoryDays(id));
			throw new IllegalStateException(SEEDING_FAILURE);
		}).given(AopTestUtils.<AccommodationInventorySeeder>getTargetObject(inventorySeeder)).seedCurrentHorizon(any());
		return seeded;
	}

	private void at(Instant instant) {
		given(clock.instant()).willReturn(instant);
	}

	private static String outcome(Callable<String> action) {
		try {
			return action.call();
		} catch (CoreException e) {
			return e.getErrorType().getCode().name();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** 동작을 한꺼번에 시작해 차례대로 결과를 모음, CoreException은 오류 코드로, 그 밖의 예외는 그대로 실패 */
	private static List<String> runConcurrently(List<Callable<String>> actions) throws Exception {
		try (var pool = Executors.newFixedThreadPool(actions.size())) {
			CountDownLatch ready = new CountDownLatch(actions.size());
			CountDownLatch start = new CountDownLatch(1);
			var futures = actions.stream().map(action -> pool.submit(() -> {
				ready.countDown();
				if (!start.await(10, TimeUnit.SECONDS)) {
					throw new IllegalStateException("start timeout");
				}
				return outcome(action);
			})).toList();
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<String> outcomes = new ArrayList<>();
			for (var future : futures) {
				outcomes.add(future.get(30, TimeUnit.SECONDS));
			}
			return outcomes;
		}
	}

	private boolean lockForShareWithoutWaiting(long id) {
		return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(transaction -> {
			try {
				jdbc.queryForObject("SELECT id FROM accommodation WHERE id = ? FOR SHARE NOWAIT", Long.class, id);
				return true;
			} catch (DataAccessException exception) {
				return false;
			}
		}));
	}

	private long createMember() {
		return new TransactionTemplate(transactionManager).execute(status -> memberRepository.save(Member.builder()
			.email(UUID.randomUUID() + "@example.test").nickname("회원").password("synthetic-password-hash").build())
			.getId());
	}

	private long accommodation(String status) {
		return accommodation(status, host);
	}

	/**
	 * 게시에 필요한 정보를 모두 갖춘 숙소(서울특별시 서울 마포구 양화로, 체크인 15:00, 체크아웃 11:00), 이미지는 없음
	 * LAST_INSERT_ID()가 같은 연결의 값을 읽도록 한 트랜잭션에서 준비
	 */
	private long accommodation(String status, long memberId) {
		return new TransactionTemplate(transactionManager).execute(transaction -> {
			long id = accommodationRepository
				.save(Accommodation.createAccommodation(memberRepository.findById(memberId).orElseThrow())).getId();
			jdbc.update(
				"INSERT INTO address (country, state, city, district, street, postal_code, latitude, longitude, "
					+ "updated_at) VALUES ('대한민국', '서울특별시', '서울', '마포구', '양화로', '04000', 37.5665, 126.978, "
					+ "NOW(6))");
			long address = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			jdbc.update("INSERT INTO occupancy_policy (max_occupancy, infant_occupancy, pet_occupancy, updated_at) "
				+ "VALUES (4, 0, 0, NOW(6))");
			long policy = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
			jdbc.update("UPDATE accommodation SET status = ?, name = '이름', description = '설명', type = 'HOUSE', "
				+ "base_price = 100000, currency = 'KRW', time_zone_id = 'Asia/Seoul', address_id = ?, "
				+ "occupancy_policy_id = ? WHERE id = ?", status, address, policy, id);
			return id;
		});
	}

	private void insertImages(long id, int count) {
		for (int index = 0; index < count; index++) {
			jdbc.update("INSERT INTO accommodation_image (accommodation_id, image_url, created_at, updated_at) "
				+ "VALUES (?, ?, NOW(6), NOW(6))", id, "https://cdn.test/" + UUID.randomUUID() + ".png");
		}
	}

	private void insertAmenity(long id, String code, int count) {
		jdbc.update("INSERT INTO accommodation_amenity (accommodation_id, amenity_code, count, created_at, updated_at) "
			+ "VALUES (?, ?, ?, NOW(6), NOW(6))", id, code, count);
	}

	/** 숙소 현지 체크아웃 시각으로 2박 예약을 넣고 예약 ID 반환 */
	private long reservation(long id, String status, Instant checkOutAt, Instant expiresAt) {
		LocalDate checkOutDate = LocalDate.ofInstant(checkOutAt, SEOUL);
		return new TransactionTemplate(transactionManager).execute(transaction -> {
			jdbc.update(
				"""
					INSERT INTO reservation (reservation_uid, reservation_code, accommodation_id, guest_id,
						check_in_date, check_out_date, check_in_at, check_out_at, time_zone_id,
						guest_count, total_price, discount_amount, currency, status, expires_at, created_at, updated_at)
					VALUES (UUID_TO_BIN(UUID()), ?, ?, ?, ?, ?, ?, ?, 'Asia/Seoul', 2, 200000, 0, 'KRW', ?, ?, NOW(6), NOW(6))
					""",
				UUID.randomUUID().toString().substring(0, 10), id, guest, checkOutDate.minusDays(2), checkOutDate,
				utc(checkOutAt.minus(Duration.ofDays(2)).plus(Duration.ofHours(4))), utc(checkOutAt), status,
				utc(expiresAt));
			return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
		});
	}

	private static LocalDateTime utc(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	private String status(long id) {
		return jdbc.queryForObject("SELECT status FROM accommodation WHERE id = ?", String.class, id);
	}

	private String name(long id) {
		return jdbc.queryForObject("SELECT name FROM accommodation WHERE id = ?", String.class, id);
	}

	private Long price(long id) {
		return jdbc.queryForObject("SELECT base_price FROM accommodation WHERE id = ?", Long.class, id);
	}

	private List<LocalTime> turnoverTimes(long id) {
		Map<String, Object> row = jdbc.queryForMap(
			"SELECT check_in_time, check_out_time FROM accommodation WHERE id = ?", id);
		return List.of(((Time)row.get("check_in_time")).toLocalTime(), ((Time)row.get("check_out_time")).toLocalTime());
	}

	private String street(long id) {
		return jdbc.queryForObject("SELECT ad.street FROM accommodation a JOIN address ad ON ad.id = a.address_id "
			+ "WHERE a.id = ?", String.class, id);
	}

	private String timeZone(long id) {
		return jdbc.queryForObject("SELECT time_zone_id FROM accommodation WHERE id = ?", String.class, id);
	}

	private Map<String, Integer> amenities(long id) {
		Map<String, Integer> amenities = new LinkedHashMap<>();
		jdbc.query("SELECT amenity_code, count FROM accommodation_amenity WHERE accommodation_id = ? ORDER BY id",
			row -> {
				amenities.put(row.getString("amenity_code"), row.getInt("count"));
			}, id);
		return amenities;
	}

	private int histories(long id) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_history WHERE accommodation_id = ?",
			Integer.class, id);
	}

	private int inventoryDays(long id) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM accommodation_inventory_day WHERE accommodation_id = ?",
			Integer.class, id);
	}

	/** 이 테스트에서 이 숙소에 남긴 검색 갱신 요청 수(검색 이벤트의 키는 숙소 UID) */
	private int searchEvents(long id) {
		String uid = jdbc.queryForObject("SELECT BIN_TO_UUID(accommodation_uid) FROM accommodation WHERE id = ?",
			String.class, id);
		return jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE id > ? AND aggregate_id = ?", Integer.class,
			outboxBaseline, uid);
	}

	/** 이 테스트에서 이 숙소에 남긴 상세 캐시 비우기 요청 수(캐시 이벤트의 키는 숙소 ID) */
	private int cacheEvents(long id) {
		return jdbc.queryForObject("SELECT COUNT(*) FROM outbox WHERE id > ? AND aggregate_id = ?", Integer.class,
			outboxBaseline, String.valueOf(id));
	}

	private void assertRejected(ThrowingCallable action, ErrorType expected) {
		assertThatThrownBy(action).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(expected));
	}

	/** 거절 코드와 error.data의 field 목록 단언 */
	private void assertRejected(ThrowingCallable action, ErrorType expected, String... fields) {
		assertThatThrownBy(action).isInstanceOfSatisfying(CoreException.class, exception -> {
			assertThat(exception.getErrorType()).isEqualTo(expected);
			assertThat(exception.getData()).asInstanceOf(InstanceOfAssertFactories.list(ErrorField.class))
				.extracting(ErrorField::field).containsExactly(fields);
		});
	}
}
