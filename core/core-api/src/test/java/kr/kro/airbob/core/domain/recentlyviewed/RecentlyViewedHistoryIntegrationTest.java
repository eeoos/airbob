package kr.kro.airbob.core.domain.recentlyviewed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.containers.GenericContainer;

import kr.kro.airbob.core.api.controller.v1.recentlyviewed.response.RecentlyViewedResponseDto;
import kr.kro.airbob.core.domain.accommodation.AccommodationReader;
import kr.kro.airbob.core.domain.accommodation.AccommodationStatus;
import kr.kro.airbob.core.domain.accommodation.RecentlyViewedAccommodationProjection;
import kr.kro.airbob.core.domain.accommodation.repository.AccommodationRepository;
import kr.kro.airbob.core.domain.wishlist.WishlistReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;
import kr.kro.airbob.testsupport.SharedContainers;

@ExtendWith(SharedContainers.CleanupExtension.class)
@Tag("context")
@DisplayName("최근 본 숙소 기록 Redis 통합 테스트")
class RecentlyViewedHistoryIntegrationTest {

	private static final String KEY = "recently_viewed_v2:7";
	private static final String OTHER_KEY = "recently_viewed_v2:8";
	/** 멤버가 숙소 ID 그대로이던 옛 형식의 키 */
	private static final String LEGACY_KEY = "recently_viewed:7";
	private static final long TTL_SECONDS = Duration.ofDays(7).toSeconds();
	private static final Instant BASE = Instant.parse("2027-01-10T02:00:00.123Z");

	private static final GenericContainer<?> REDIS = SharedContainers.REDIS;
	private static LettuceConnectionFactory connections;
	private static StringRedisTemplate redis;
	private final AdjustableClock clock = new AdjustableClock(BASE);
	private AccommodationRepository accommodations;
	private WishlistReader wishlists;
	private RecentlyViewedReader reader;
	private RecentlyViewedService service;

	@BeforeAll
	static void connect() {
		connections = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
		connections.afterPropertiesSet();
		connections.start();
		redis = new StringRedisTemplate(connections);
	}

	@AfterAll
	static void disconnect() {
		if (connections != null)
			connections.destroy();
	}

	@BeforeEach
	void fixture() {
		redis.delete(List.of(KEY, OTHER_KEY, LEGACY_KEY));
		accommodations = mock(AccommodationRepository.class);
		wishlists = mock(WishlistReader.class);
		reader = new RecentlyViewedReader(redis);
		// MySQL은 목 저장소라 트랜잭션은 흉내만
		service = new RecentlyViewedService(reader, new RecentlyViewedWriter(redis, clock),
			new AccommodationReader(accommodations), wishlists, mock(PlatformTransactionManager.class));
	}

	@Test
	@DisplayName("같은 숙소를 다시 기록하면 항목을 늘리지 않고 시각만 바꿔 맨 앞으로 옮기며 목록 전체의 만료를 7일로 다시 잡는다")
	void revisitingUpdatesTheTimestampWithoutDuplicatingTheAccommodationAndRefreshesWholeHistoryTtl() {
		givenPublished();
		recordAt(31, BASE);
		recordAt(32, BASE.plusSeconds(1));
		redis.expire(KEY, Duration.ofHours(1));

		recordAt(31, BASE.plusSeconds(2));

		assertThat(reader.readRecent(7L)).containsExactly(
			new RecentlyViewedEntry(31L, BASE.plusSeconds(2)), new RecentlyViewedEntry(32L, BASE.plusSeconds(1)));
		assertThat(redis.opsForZSet().size(KEY)).isEqualTo(2);
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
		then(accommodations).should(times(3))
			.existsByIdAndStatus(anyLong(), eq(AccommodationStatus.PUBLISHED));
		then(accommodations).shouldHaveNoMoreInteractions();
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("100개에서 새 숙소를 기록하면 가장 오래된 기록 하나만 빠지고 다른 회원의 기록은 그대로다")
	void addingPastTheLimitKeepsTheLatestHundredAndDoesNotTouchAnotherMember() {
		givenPublished();
		seedHundred();
		redis.opsForZSet().add(OTHER_KEY, member(1), 1D);

		recordAt(101, BASE.plusSeconds(101));

		assertThat(recordedIds()).hasSize(100).first().isEqualTo(101L);
		assertThat(recordedIds()).doesNotContain(1L).contains(2L);
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly(member(1));
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
	}

	@Test
	@DisplayName("100개에서 이미 있는 숙소를 다시 기록하면 아무 기록도 지우지 않고 그 숙소만 맨 앞으로 옮긴다")
	void removesNothingWhenReRecordingAtTheLimit() {
		givenPublished();
		seedHundred();

		recordAt(1, BASE.plusSeconds(101));

		assertThat(recordedIds()).hasSize(100).first().isEqualTo(1L);
		assertThat(recordedIds()).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(1, 100).boxed().toList());
	}

	@Test
	@DisplayName("100개에 새 숙소 8개를 동시에 기록하면 최신 100개만 남는다")
	void concurrentAddsKeepExactlyTheLatestHundredUniqueIds() throws Exception {
		givenPublished();
		seedHundred();
		clock.set(BASE.plusSeconds(101));

		recordConcurrently(LongStream.rangeClosed(101, 108).boxed().toList());

		assertThat(recordedIds()).containsExactlyInAnyOrderElementsOf(LongStream.rangeClosed(9, 108).boxed().toList());
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
	}

	@Test
	@DisplayName("99개에 새 숙소 둘을 동시에 기록하면 둘 다 남고 가장 오래된 기존 기록 하나만 빠진다")
	void dropsOnlyTheOldestOnConcurrentAddsOfTwoNewAccommodationsAtNinetyNine() throws Exception {
		givenPublished();
		seedNinetyNineAnHourAgo();
		redis.expire(KEY, Duration.ofHours(1));
		clock.set(BASE);

		recordConcurrently(List.of(201L, 202L));

		assertThat(recordedIds()).hasSize(100).contains(201L, 202L).doesNotContain(1L).contains(2L);
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
	}

	@Test
	@DisplayName("99개에 같은 새 숙소를 두 번 동시에 기록하면 기존 99개와 그 숙소 하나가 남는다")
	void keepsOneEntryOnConcurrentAddsOfTheSameAccommodationAtNinetyNine() throws Exception {
		givenPublished();
		seedNinetyNineAnHourAgo();
		redis.expire(KEY, Duration.ofHours(1));
		clock.set(BASE);

		recordConcurrently(List.of(201L, 201L));

		assertThat(recordedIds()).hasSize(100).first().isEqualTo(201L);
		assertThat(recordedIds()).containsAll(LongStream.rangeClosed(1, 99).boxed().toList());
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
	}

	@Test
	@DisplayName("같은 밀리초 기록은 숙소 ID를 숫자로 비교해 내림차순이고, 저장 값은 19자리 0 채움 숫자다")
	void ordersSameMillisecondRecordsByNumericIdDescending() {
		givenPublished();
		clock.set(BASE);
		for (long id : List.of(9L, 31L, 10L))
			service.addRecentlyViewed(id, 7L);

		assertThat(recordedIds()).containsExactly(31L, 10L, 9L);
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1))
			.containsExactly("0000000000000000031", "0000000000000000010", "0000000000000000009");
	}

	@Test
	@DisplayName("같은 밀리초의 가장 오래된 기록이 여럿이면 한도로 밀려나는 것은 목록 맨 끝 기록이다")
	void dropsTheLastRecordOfTheListWithinTheSameMillisecondAtTheLimit() {
		givenPublished();
		clock.set(BASE);
		service.addRecentlyViewed(9L, 7L);
		service.addRecentlyViewed(10L, 7L);
		for (long id = 101; id <= 198; id++)
			recordAt(id, BASE.plusSeconds(id));
		assertThat(recordedIds()).hasSize(100).endsWith(10L, 9L);

		recordAt(199, BASE.plusSeconds(199));

		assertThat(recordedIds()).hasSize(100).endsWith(10L).doesNotContain(9L);
	}

	@Test
	@DisplayName("같은 숙소의 기록이 늦게 도착해도 저장된 시각보다 이르면 시각을 되돌리지 않는다")
	void keepsTheLaterTimestampWhenAStaleRecordArrivesLater() {
		givenPublished();
		recordAt(32, BASE.plusSeconds(1));
		recordAt(31, BASE.plusSeconds(2));

		recordAt(31, BASE);

		assertThat(reader.readRecent(7L)).containsExactly(
			new RecentlyViewedEntry(31L, BASE.plusSeconds(2)), new RecentlyViewedEntry(32L, BASE.plusSeconds(1)));
	}

	@Test
	@DisplayName("삭제는 같은 요청을 다시 보내도, 없거나 0 이하인 숙소 ID여도 성공하고 남은 기록의 만료와 다른 회원의 기록을 바꾸지 않는다")
	void removalIsIdempotentAndDoesNotRefreshTheRemainingHistoryTtl() {
		givenPublished();
		recordAt(31, BASE);
		recordAt(32, BASE.plusSeconds(1));
		redis.opsForZSet().add(OTHER_KEY, member(31), 1D);
		redis.expire(KEY, Duration.ofHours(1));

		service.removeRecentlyViewed(31L, 7L);
		service.removeRecentlyViewed(31L, 7L);
		service.removeRecentlyViewed(999L, 7L);
		service.removeRecentlyViewed(0L, 7L);
		service.removeRecentlyViewed(-1L, 7L);
		assertThat(recordedIds()).containsExactly(32L);
		assertThat(redis.getExpire(KEY)).isBetween(3595L, 3600L);
		assertThat(redis.opsForZSet().range(OTHER_KEY, 0, -1)).containsExactly(member(31));
		service.removeRecentlyViewed(32L, 7L);
		assertThat(redis.hasKey(KEY)).isFalse();
		// 게시 확인은 기록 두 번뿐, 삭제는 숙소를 읽지 않음
		then(accommodations).should(times(2)).existsByIdAndStatus(anyLong(), eq(AccommodationStatus.PUBLISHED));
		then(accommodations).shouldHaveNoMoreInteractions();
		then(wishlists).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(longs = {0L, -1L, 999L})
	@DisplayName("게시 숙소가 아니면(없는 숙소, 0 이하 ID 포함) 404(A001)로 거절하고 기존 기록과 만료를 바꾸지 않는다")
	void rejectsAccommodationThatIsNotPublishedWithoutRecording(long accommodationId) {
		given(accommodations.existsByIdAndStatus(31L, AccommodationStatus.PUBLISHED)).willReturn(true);
		recordAt(31, BASE);
		redis.expire(KEY, Duration.ofHours(1));

		assertThatThrownBy(() -> service.addRecentlyViewed(accommodationId, 7L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));

		assertThat(reader.readRecent(7L)).containsExactly(new RecentlyViewedEntry(31L, BASE));
		assertThat(redis.getExpire(KEY)).isBetween(3595L, 3600L);
		then(accommodations).should().existsByIdAndStatus(accommodationId, AccommodationStatus.PUBLISHED);
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("숨긴(게시 중단) 기록도 100개에 세어 새 기록이 넘치면 숨긴 것을 포함해 가장 오래된 기록 하나만 빠진다")
	void countsHiddenHistoryTowardTheLimit() {
		givenPublished();
		seedHundred();
		given(accommodations.findWithAddressAndReviewSummaryByIdInAndStatusNot(anyList(),
			eq(AccommodationStatus.DELETED))).willReturn(LongStream.rangeClosed(1, 100)
				.mapToObj(id -> card(id, id == 50 ? AccommodationStatus.UNPUBLISHED : AccommodationStatus.PUBLISHED))
				.toList());
		given(wishlists.readWishlistedAccommodationIds(eq(7L), anyList())).willReturn(Set.of());

		assertThat(service.getRecentlyViewed(7L)).hasSize(99);
		recordAt(101, BASE.plusSeconds(101));

		assertThat(recordedIds()).hasSize(100).contains(50L).doesNotContain(1L);
	}

	@Test
	@DisplayName("없는 숙소의 기록은 조회할 때 응답에서 빼고 기록에서도 지운다")
	void forgetsHistoryOfMissingAccommodationOnRead() {
		redis.opsForZSet().add(KEY, member(999), 1D);
		given(
			accommodations.findWithAddressAndReviewSummaryByIdInAndStatusNot(anyList(),
				eq(AccommodationStatus.DELETED)))
			.willReturn(List.of());

		var result = RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(7L));
		assertThat(result.accommodations()).isEmpty();
		assertThat(result.totalCount()).isZero();
		assertThat(redis.hasKey(KEY)).isFalse();
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("조회는 저장된 순서(같은 밀리초는 숫자 ID 내림차순)대로 응답하고 만료를 바꾸지 않는다")
	void keepsStoredOrderOnReadWithoutRefreshingExpiry() {
		givenPublished();
		clock.set(BASE);
		for (long id : List.of(9L, 10L, 31L))
			service.addRecentlyViewed(id, 7L);
		redis.expire(KEY, Duration.ofHours(1));
		given(
			accommodations.findWithAddressAndReviewSummaryByIdInAndStatusNot(anyList(),
				eq(AccommodationStatus.DELETED)))
			.willReturn(List.of(card(10L), card(31L), card(9L)));
		given(wishlists.readWishlistedAccommodationIds(eq(7L), anyList())).willReturn(Set.of(10L));

		var result = RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(7L));
		assertThat(result.accommodations()).extracting(item -> item.accommodationId()).containsExactly(31L, 10L, 9L);
		assertThat(result.accommodations()).allSatisfy(item -> {
			assertThat(item.viewedAt()).isEqualTo(BASE);
			assertThat(item.reviewSummary().totalCount()).isZero();
			assertThat(item.reviewSummary().averageRating()).isZero();
		});
		assertThat(result.totalCount()).isEqualTo(3);
		assertThat(redis.getExpire(KEY)).isBetween(3595L, 3600L);
	}

	@Test
	@DisplayName("멤버 형식이 다른 옛 키가 남아 있어도 기록·조회·삭제는 새 키만 다루고 옛 키의 멤버와 만료를 바꾸지 않는다")
	void ignoresLegacyKeyWithUnpaddedMembers() {
		redis.opsForZSet().add(LEGACY_KEY, "31", 1D);
		redis.expire(LEGACY_KEY, Duration.ofHours(1));
		givenPublished();
		given(accommodations.findWithAddressAndReviewSummaryByIdInAndStatusNot(anyList(),
			eq(AccommodationStatus.DELETED))).willReturn(List.of(card(31L)));
		given(wishlists.readWishlistedAccommodationIds(eq(7L), anyList())).willReturn(Set.of());

		recordAt(31, BASE);
		assertThat(service.getRecentlyViewed(7L)).extracting(RecentlyViewedAccommodation::viewedAt)
			.containsExactly(BASE);
		service.removeRecentlyViewed(31L, 7L);

		assertThat(redis.hasKey(KEY)).isFalse();
		assertThat(redis.opsForZSet().rangeWithScores(LEGACY_KEY, 0, -1))
			.extracting(ZSetOperations.TypedTuple::getValue, ZSetOperations.TypedTuple::getScore)
			.containsExactly(tuple("31", 1D));
		assertThat(redis.getExpire(LEGACY_KEY)).isBetween(3595L, 3600L);
	}

	@Test
	@DisplayName("만료된 기록은 MySQL을 읽지 않고 빈 목록이다")
	void expiredHistoryReturnsAnEmptyListWithoutReadingMySql() {
		redis.opsForZSet().add(KEY, member(31), 1D);
		redis.expire(KEY, Duration.ZERO);
		assertThat(
			RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(7L)).totalCount())
			.isZero();
		then(accommodations).shouldHaveNoInteractions();
		then(wishlists).shouldHaveNoInteractions();
	}

	private void givenPublished() {
		given(accommodations.existsByIdAndStatus(anyLong(), eq(AccommodationStatus.PUBLISHED))).willReturn(true);
	}

	private void recordAt(long id, Instant viewedAt) {
		clock.set(viewedAt);
		service.addRecentlyViewed(id, 7L);
	}

	/** 숙소 1~100을 1초 간격으로 기록, 1이 가장 오래됨 */
	private void seedHundred() {
		LongStream.rangeClosed(1, 100).forEach(id -> recordAt(id, BASE.plusSeconds(id)));
	}

	/** 숙소 1~99를 1시간 전부터 1초 간격으로 기록, 1이 가장 오래됨 */
	private void seedNinetyNineAnHourAgo() {
		Instant anHourAgo = BASE.minus(Duration.ofHours(1));
		LongStream.rangeClosed(1, 99).forEach(id -> recordAt(id, anHourAgo.plusSeconds(id)));
	}

	/** 모든 요청이 준비된 뒤 같은 순간에 출발시킨 기록 요청들, 시각은 지금 시계 값 */
	private void recordConcurrently(List<Long> ids) throws Exception {
		var ready = new CountDownLatch(ids.size());
		var start = new CountDownLatch(1);
		try (var executor = Executors.newFixedThreadPool(ids.size())) {
			var futures = ids.stream().map(id -> executor.submit(() -> {
				ready.countDown();
				assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
				service.addRecentlyViewed(id, 7L);
				return null;
			})).toList();
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (var future : futures)
				future.get(20, TimeUnit.SECONDS);
		}
	}

	/** 최근 본 순서의 숙소 ID */
	private List<Long> recordedIds() {
		return reader.readRecent(7L).stream().map(RecentlyViewedEntry::accommodationId).toList();
	}

	/** 저장 형식(19자리 0 채움 숫자)의 ZSET 멤버 */
	private static String member(long id) {
		return String.format("%019d", id);
	}

	private RecentlyViewedAccommodationProjection card(long id) {
		return card(id, AccommodationStatus.PUBLISHED);
	}

	private RecentlyViewedAccommodationProjection card(long id, AccommodationStatus status) {
		return new RecentlyViewedAccommodationProjection(id, status, "테스트 숙소", null, null, null, null, null, null,
			null);
	}

	/** 테스트가 기록 시각을 정하는 시계 */
	static final class AdjustableClock extends Clock {
		private final AtomicReference<Instant> instant;

		private AdjustableClock(Instant instant) {
			this.instant = new AtomicReference<>(instant);
		}

		void set(Instant instant) {
			this.instant.set(instant);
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
}
