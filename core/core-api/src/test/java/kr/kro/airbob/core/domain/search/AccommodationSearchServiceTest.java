package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.RangeRelation;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import co.elastic.clients.elasticsearch.core.search.Hit;
import co.elastic.clients.elasticsearch.core.search.HitsMetadata;
import co.elastic.clients.elasticsearch.core.search.TotalHits;
import co.elastic.clients.elasticsearch.core.search.TotalHitsRelation;
import kr.kro.airbob.core.api.controller.v1.search.request.AccommodationSearchRequestDto;
import kr.kro.airbob.core.domain.reservation.policy.BookingWindowProvider;
import kr.kro.airbob.core.domain.reservation.policy.StayTimeZones;
import kr.kro.airbob.core.domain.search.port.SearchWishlistReader;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 검색 서비스 테스트")
class AccommodationSearchServiceTest {

	@Mock
	private ElasticsearchAsyncClient esClient;

	@Mock
	private SearchWishlistReader wishlistReader;

	@Mock
	private BookingWindowProvider bookingWindowProvider;

	private AccommodationSearchService accommodationSearchService;

	@BeforeEach
	void setUp() {
		accommodationSearchService = new AccommodationSearchService(
			new AccommodationDocumentReader(esClient), wishlistReader, bookingWindowProvider);
	}

	@Test
	@DisplayName("어느 숙소 현지 3개월 예약 창에도 들지 않는 날짜는 빈 결과를 반환한다")
	void returnsEmptyWhenNoTimeZoneCanBookStay() {
		AccommodationSearchRequestDto.Condition request = dateRequest(
			LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13));
		request.setDestination("Seoul");
		given(bookingWindowProvider.eligibleTimeZonesForStay(
			request.getCheckIn(), request.getCheckOut())).willReturn(StayTimeZones.NONE);

		var result = accommodationSearchService.getSearchResults(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
			0,
			null);

		assertThat(result.items()).isEmpty();
		assertThat(result.totalElements()).isZero();
		then(esClient).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("날짜 검색은 숙박일이 현지 3개월 창 안에 있는 시간대의 숙소만 대상으로 한다")
	void filtersDateSearchByEligibleAccommodationTimeZones() {
		AccommodationSearchRequestDto.Condition request = dateRequest(
			LocalDate.of(2026, 8, 12), LocalDate.of(2026, 8, 13));

		Query query = new AccommodationDocumentReader(esClient).buildQuery(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
			new StayTimeZones(Set.of("Asia/Seoul", "Pacific/Auckland"), Map.of()));

		assertThat(query.bool().filter())
			.anySatisfy(filter -> {
				assertThat(filter.isTerms()).isTrue();
				assertThat(filter.terms().field()).isEqualTo("timeZoneId");
				assertThat(filter.terms().terms().value())
					.extracting(value -> value.stringValue())
					.containsExactly("Asia/Seoul", "Pacific/Auckland");
			});
		assertThat(query.bool().mustNot())
			.anySatisfy(mustNot -> {
				assertThat(mustNot.isRange()).isTrue();
				assertThat(mustNot.range().date().field()).isEqualTo("reservationRanges");
				assertThat(mustNot.range().date().gte()).isEqualTo("2026-08-12");
				assertThat(mustNot.range().date().lt()).isEqualTo("2026-08-13");
				assertThat(mustNot.range().date().relation()).isEqualTo(RangeRelation.Intersects);
			});
	}

	@Test
	@DisplayName("Elasticsearch 연결 실패를 정상적인 빈 검색 결과로 숨기지 않는다")
	void throwsServiceUnavailableWhenElasticsearchCannotBeReached() throws IOException {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.failedFuture(new IOException("connection refused")));

		assertThatThrownBy(() -> accommodationSearchService.getSearchResults(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
			0,
			null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE));
		then(wishlistReader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("검색 장애는 리더가 로그하지 않고 원인을 담아 넘긴다(처리기가 WARN 한 건으로 기록)")
	void leavesLoggingTheSearchFailureToTheAdvice() throws IOException {
		Logger readerLogger = (Logger)LoggerFactory.getLogger(AccommodationDocumentReader.class);
		ListAppender<ILoggingEvent> logs = new ListAppender<>();
		logs.start();
		readerLogger.addAppender(logs);
		IOException cause = new IOException("connection refused");
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.failedFuture(cause));
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");

		try {
			assertThatThrownBy(() -> accommodationSearchService.getSearchResults(
				request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
				0,
				null))
				.isInstanceOfSatisfying(CoreException.class,
					exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE))
				.hasCause(cause);
			assertThat(logs.list).isEmpty();
		} finally {
			readerLogger.detachAppender(logs);
		}
	}

	@Test
	@DisplayName("Elasticsearch 오류 응답도 검색 서비스 장애로 명시한다")
	void throwsServiceUnavailableWhenElasticsearchRejectsSearch() throws IOException {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.failedFuture(mock(ElasticsearchException.class)));

		assertThatThrownBy(() -> accommodationSearchService.getSearchResults(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
			0,
			null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE));
		then(wishlistReader).shouldHaveNoInteractions();
	}

	@Test
	@DisplayName("연결 풀을 기다리다 시간이 지나면 검색 서비스 장애로 명시한다")
	void throwsServiceUnavailableWhenConnectionPoolWaitTimesOut() throws IOException {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");
		// 비동기 호출은 풀 대기 초과(DeadlineTimeoutException, TimeoutException)를 그대로 실패 원인으로 줌
		TimeoutException poolTimeout = new TimeoutException("connection pool deadline");
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.failedFuture(poolTimeout));

		assertThatThrownBy(() -> accommodationSearchService.getSearchResults(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()), 0, null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE))
			.hasCause(poolTimeout);
	}

	@Test
	@DisplayName("검색 엔진·연결·시간 초과가 아닌 클라이언트 실행 오류는 검색 서비스 장애로 바꾸지 않는다")
	void keepsOtherClientRuntimeFailures() throws IOException {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");
		RuntimeException failure = new IllegalStateException("unexpected");
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.failedFuture(failure));

		assertThatThrownBy(() -> accommodationSearchService.getSearchResults(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()), 0, null))
			.isSameAs(failure);
	}

	@Test
	@DisplayName("검색 클라이언트가 Error로 실패하면 같은 Error를 그대로 던진다")
	void rethrowsTheSameErrorFromTheSearchClient() {
		AssertionError error = new AssertionError("broken");
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.failedFuture(error));

		assertThatThrownBy(() -> accommodationSearchService.getSearchResults(seoulSearch(), 0, null)).isSameAs(error);
	}

	@Test
	@DisplayName("검색을 기다리다 인터럽트되면 검색을 취소하고 인터럽트 상태를 남긴 채 검색 서비스 장애로 명시한다")
	void cancelsSearchAndKeepsInterruptStatusWhenInterrupted() throws Exception {
		CompletableFuture<SearchResponse<AccommodationDocument>> pending = new CompletableFuture<>();
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class))).willReturn(pending);
		AtomicReference<Throwable> failure = new AtomicReference<>();
		AtomicBoolean interrupted = new AtomicBoolean();
		Thread searching = Thread.ofPlatform().start(() -> {
			try {
				accommodationSearchService.getSearchResults(seoulSearch(), 0, null);
			} catch (Throwable thrown) {
				failure.set(thrown);
				interrupted.set(Thread.currentThread().isInterrupted());
			}
		});
		await().atMost(Duration.ofSeconds(5)).until(() -> searching.getState() == Thread.State.TIMED_WAITING);

		searching.interrupt();
		searching.join(Duration.ofSeconds(5));

		assertThat(failure.get()).isInstanceOfSatisfying(CoreException.class,
			exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE));
		assertThat(interrupted).isTrue();
		assertThat(pending).isCancelled();
	}

	@Test
	@DisplayName("검색 요청을 시작하는 데 걸린 시간도 10초 기한에 넣는다")
	void countsTheTimeToStartTheSearchWithinTheDeadline() {
		// 새 연결의 DNS 조회처럼 요청 시작이 호출 스레드에서 2초 걸림
		CompletableFuture<SearchResponse<AccommodationDocument>> pending = new CompletableFuture<>();
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class))).willAnswer(invocation -> {
			Thread.sleep(2_000);
			return pending;
		});
		long startedAt = System.nanoTime();

		assertThatThrownBy(() -> accommodationSearchService.getSearchResults(seoulSearch(), 0, null))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE));
		assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(11));
		assertThat(pending).isCancelled();
	}

	private static AccommodationSearchCondition seoulSearch() {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");
		return request.toCondition(new AccommodationSearchRequestDto.MapBounds());
	}

	@Test
	@DisplayName("1만 건을 넘는 검색은 Elasticsearch 기본 상한을 유지한다")
	@SuppressWarnings("unchecked")
	void keepsDefaultTotalHitsBoundBeyondElasticsearchThreshold() throws IOException {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setDestination("Seoul");
		AccommodationDocument document = AccommodationDocument.builder()
			.id("accommodation-1")
			.accommodationId(1L)
			.name("숙소")
			.basePrice(100_000L)
			.currency("KRW")
			.type("ENTIRE_PLACE")
			.location(AccommodationDocument.Location.builder().lat(37.5).lon(127.0).build())
			.averageRating(5.0)
			.reviewCount(10)
			.build();
		Hit<AccommodationDocument> hit = mock(Hit.class);
		HitsMetadata<AccommodationDocument> hits = mock(HitsMetadata.class);
		SearchResponse<AccommodationDocument> response = mock(SearchResponse.class);
		given(hit.source()).willReturn(document);
		given(hits.hits()).willReturn(List.of(hit));
		given(hits.total()).willReturn(TotalHits.of(total -> total
			.value(10_000L)
			.relation(TotalHitsRelation.Gte)));
		given(response.hits()).willReturn(hits);
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class)))
			.willReturn(CompletableFuture.completedFuture(response));

		var result = accommodationSearchService.getSearchResults(
			request.toCondition(new AccommodationSearchRequestDto.MapBounds()),
			0,
			null);

		ArgumentCaptor<SearchRequest> requestCaptor = ArgumentCaptor.forClass(SearchRequest.class);
		then(esClient).should().search(requestCaptor.capture(), eq(AccommodationDocument.class));
		assertThat(requestCaptor.getValue().trackTotalHits()).isNull();
		assertThat(result.totalElements()).isEqualTo(10_000L);
		assertThat(result.totalPages()).isEqualTo(15);
	}

	private AccommodationSearchRequestDto.Condition dateRequest(
		LocalDate checkIn,
		LocalDate checkOut) {
		AccommodationSearchRequestDto.Condition request = new AccommodationSearchRequestDto.Condition();
		request.setCheckIn(checkIn);
		request.setCheckOut(checkOut);
		return request;
	}
}
