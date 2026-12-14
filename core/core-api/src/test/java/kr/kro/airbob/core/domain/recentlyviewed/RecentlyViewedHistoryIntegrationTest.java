package kr.kro.airbob.core.domain.recentlyviewed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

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
class RecentlyViewedHistoryIntegrationTest {

	private static final String KEY = "recently_viewed:7";
	private static final String OTHER_KEY = "recently_viewed:8";
	private static final long TTL_SECONDS = Duration.ofDays(7).toSeconds();

	private static final GenericContainer<?> REDIS = SharedContainers.REDIS;
	private static LettuceConnectionFactory connections;
	private static StringRedisTemplate redis;
	private AccommodationRepository accommodations;
	private WishlistReader wishlists;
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
		redis.delete(List.of(KEY, OTHER_KEY));
		accommodations = mock(AccommodationRepository.class);
		wishlists = mock(WishlistReader.class);
		service = new RecentlyViewedService(
			new RecentlyViewedReader(redis), new RecentlyViewedWriter(redis, Clock.systemUTC()),
			new AccommodationReader(accommodations),
			wishlists);
	}

	@Test
	void revisitingUpdatesTheTimestampWithoutDuplicatingTheAccommodationAndRefreshesWholeHistoryTtl() {
		redis.opsForZSet().add(KEY, "31", 1D);
		redis.opsForZSet().add(KEY, "32", 2D);
		redis.expire(KEY, Duration.ofHours(1));
		givenPublished();
		long before = System.currentTimeMillis();
		service.addRecentlyViewed(31L, 7L);
		long after = System.currentTimeMillis();

		assertThat(redis.opsForZSet().size(KEY)).isEqualTo(2);
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, -1)).containsExactly("31", "32");
		assertThat(redis.opsForZSet().score(KEY, "31")).isBetween((double)before, (double)after);
		assertThat(redis.opsForZSet().score(KEY, "32")).isEqualTo(2D);
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
		then(accommodations).should().existsByIdAndStatus(31L, AccommodationStatus.PUBLISHED);
		then(accommodations).shouldHaveNoMoreInteractions();
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	void addingPastTheLimitKeepsTheLatestHundredAndDoesNotTouchAnotherMember() {
		seedHundred();
		redis.opsForZSet().add(OTHER_KEY, "1", 1D);
		givenPublished();
		service.addRecentlyViewed(101L, 7L);

		assertThat(redis.opsForZSet().size(KEY)).isEqualTo(100);
		assertThat(redis.opsForZSet().score(KEY, "1")).isNull();
		assertThat(redis.opsForZSet().reverseRange(KEY, 0, 0)).containsExactly("101");
		assertThat(redis.opsForZSet().reverseRange(OTHER_KEY, 0, -1)).containsExactly("1");
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
	}

	@Test
	void concurrentAddsKeepExactlyTheLatestHundredUniqueIds() throws Exception {
		seedHundred();
		givenPublished();
		StringRedisTemplate interleavedTemplate = spy(redis);
		ZSetOperations<String, String> operations = spy(redis.opsForZSet());
		willReturn(operations).given(interleavedTemplate).opsForZSet();
		var boundary = new CyclicBarrier(8);
		// 별도 ZCARD와 삭제 명령 사이에 다른 요청이 끼는 순서를 실제 Redis에서 고정한다.
		willAnswer(invocation -> {
			boundary.await(10, TimeUnit.SECONDS);
			Long size = redis.opsForZSet().size(KEY);
			boundary.await(10, TimeUnit.SECONDS);
			return size;
		}).given(operations).size(KEY);
		var concurrentService = new RecentlyViewedService(new RecentlyViewedReader(interleavedTemplate),
			new RecentlyViewedWriter(interleavedTemplate, Clock.systemUTC()), new AccommodationReader(accommodations),
			wishlists);
		try (var executor = Executors.newFixedThreadPool(8)) {
			var futures = IntStream.rangeClosed(101, 108)
				.mapToObj(id -> executor.submit(() -> concurrentService.addRecentlyViewed((long)id, 7L))).toList();
			for (var future : futures)
				future.get(20, TimeUnit.SECONDS);
		}
		assertThat(redis.opsForZSet().range(KEY, 0, -1))
			.containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(9, 108).mapToObj(String::valueOf).toList());
		assertThat(redis.getExpire(KEY)).isBetween(TTL_SECONDS - 5, TTL_SECONDS);
	}

	@Test
	void removalIsIdempotentAndDoesNotRefreshTheRemainingHistoryTtl() {
		redis.opsForZSet().add(KEY, "31", 1D);
		redis.opsForZSet().add(KEY, "32", 2D);
		redis.opsForZSet().add(OTHER_KEY, "31", 1D);
		redis.expire(KEY, Duration.ofHours(1));

		service.removeRecentlyViewed(31L, 7L);
		service.removeRecentlyViewed(31L, 7L);
		service.removeRecentlyViewed(999L, 7L);
		assertThat(redis.opsForZSet().range(KEY, 0, -1)).containsExactly("32");
		assertThat(redis.getExpire(KEY)).isBetween(3595L, 3600L);
		assertThat(redis.opsForZSet().range(OTHER_KEY, 0, -1)).containsExactly("31");
		service.removeRecentlyViewed(32L, 7L);
		assertThat(redis.hasKey(KEY)).isFalse();
		then(accommodations).shouldHaveNoInteractions();
		then(wishlists).shouldHaveNoInteractions();
	}

	@ParameterizedTest
	@ValueSource(longs = {0L, -1L, 999L})
	@DisplayName("게시 숙소가 아니면(없는 숙소, 0 이하 ID 포함) 404(A001)로 거절하고 기록하지 않는다")
	void rejectsAccommodationThatIsNotPublishedWithoutRecording(long accommodationId) {
		assertThatThrownBy(() -> service.addRecentlyViewed(accommodationId, 7L))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.ACCOMMODATION_NOT_FOUND));

		assertThat(redis.hasKey(KEY)).isFalse();
		then(accommodations).should().existsByIdAndStatus(accommodationId, AccommodationStatus.PUBLISHED);
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("기록한 뒤 게시가 끝난 숙소는 조회할 때 응답에서 빼고 기록에서도 지운다")
	void readRemovesHistoryOfAccommodationNoLongerPublished() {
		redis.opsForZSet().add(KEY, "999", 1D);
		given(
			accommodations.findWithAddressAndReviewSummaryByIdInAndStatus(anyList(), eq(AccommodationStatus.PUBLISHED)))
			.willReturn(List.of());

		var result = RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(7L));
		assertThat(result.accommodations()).isEmpty();
		assertThat(result.totalCount()).isZero();
		assertThat(redis.hasKey(KEY)).isFalse();
		then(wishlists).shouldHaveNoInteractions();
	}

	@Test
	void readKeepsRedisTieOrderAndDoesNotRefreshExpiry() {
		long score = Instant.parse("2027-01-10T02:00:00.123Z").toEpochMilli();
		for (String id : List.of("9", "10", "31"))
			redis.opsForZSet().add(KEY, id, score);
		redis.expire(KEY, Duration.ofHours(1));
		given(
			accommodations.findWithAddressAndReviewSummaryByIdInAndStatus(anyList(), eq(AccommodationStatus.PUBLISHED)))
			.willReturn(List.of(card(10L), card(31L), card(9L)));
		given(wishlists.readWishlistedAccommodationIds(eq(7L), anyList())).willReturn(Set.of(10L));

		var result = RecentlyViewedResponseDto.RecentlyViewedAccommodationInfos.from(service.getRecentlyViewed(7L));
		assertThat(result.accommodations()).extracting(item -> item.accommodationId()).containsExactly(9L, 31L, 10L);
		assertThat(result.accommodations()).allSatisfy(item -> {
			assertThat(item.viewedAt()).isEqualTo(Instant.ofEpochMilli(score));
			assertThat(item.reviewSummary().totalCount()).isZero();
			assertThat(item.reviewSummary().averageRating()).isZero();
		});
		assertThat(result.totalCount()).isEqualTo(3);
		assertThat(redis.getExpire(KEY)).isBetween(3595L, 3600L);
	}

	@Test
	void expiredHistoryReturnsAnEmptyListWithoutReadingMySql() {
		redis.opsForZSet().add(KEY, "31", 1D);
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

	private void seedHundred() {
		IntStream.rangeClosed(1, 100).forEach(id -> redis.opsForZSet().add(KEY, String.valueOf(id), (double)id));
	}

	private RecentlyViewedAccommodationProjection card(long id) {
		return new RecentlyViewedAccommodationProjection(id, "테스트 숙소", null, null, null, null, null, null, null);
	}
}
