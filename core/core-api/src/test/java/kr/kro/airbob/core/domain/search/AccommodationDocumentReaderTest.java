package kr.kro.airbob.core.domain.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import co.elastic.clients.elasticsearch.ElasticsearchAsyncClient;
import co.elastic.clients.elasticsearch.core.SearchRequest;
import co.elastic.clients.elasticsearch.core.SearchResponse;
import kr.kro.airbob.core.domain.reservation.policy.StayTimeZones;
import kr.kro.airbob.core.support.error.CoreException;
import kr.kro.airbob.core.support.error.ErrorType;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 검색 문서 조회 단위 테스트")
class AccommodationDocumentReaderTest {

	private static final AccommodationSearchCondition SEOUL = new AccommodationSearchCondition("서울", null, null,
		null, null, 1, null, null, null, null);

	@Mock
	private ElasticsearchAsyncClient esClient;

	@Test
	@Timeout(value = 5, unit = TimeUnit.SECONDS)
	@DisplayName("기한이 지나 요청을 취소할 때 클라이언트가 예외를 던져도 503(SE001)이다")
	void failsWithSearchUnavailableWhenCancellingAfterTheDeadlineThrows() {
		CancelFailingFuture pending = new CancelFailingFuture(true);
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class))).willReturn(pending);

		assertSearchUnavailable();
		assertThat(pending.cancelled).isTrue();
	}

	@Test
	@DisplayName("기다리는 중 인터럽트되어 요청을 취소할 때 클라이언트가 예외를 던져도 503(SE001)이고 인터럽트 표시를 남긴다")
	void failsWithSearchUnavailableWhenCancellingAfterInterruptThrows() {
		CancelFailingFuture pending = new CancelFailingFuture(false);
		given(esClient.search(any(SearchRequest.class), eq(AccommodationDocument.class))).willReturn(pending);

		Thread.currentThread().interrupt();
		try {
			assertSearchUnavailable();
			assertThat(Thread.currentThread().isInterrupted()).isTrue();
		} finally {
			Thread.interrupted();
		}
		assertThat(pending.cancelled).isTrue();
	}

	private void assertSearchUnavailable() {
		AccommodationDocumentReader reader = new AccommodationDocumentReader(esClient);
		assertThatThrownBy(() -> reader.search(SEOUL, StayTimeZones.NONE, 0))
			.isInstanceOfSatisfying(CoreException.class,
				exception -> assertThat(exception.getErrorType()).isEqualTo(ErrorType.SEARCH_UNAVAILABLE));
	}

	// 끝나지 않는 요청, 취소하면 클라이언트 경합처럼 예외를 던짐(MultiBufferEntity.releaseResources)
	// pastDeadline이면 기한까지 기다리지 않고 바로 기한 초과
	private static class CancelFailingFuture extends CompletableFuture<SearchResponse<AccommodationDocument>> {

		private final boolean pastDeadline;
		private volatile boolean cancelled;

		CancelFailingFuture(boolean pastDeadline) {
			this.pastDeadline = pastDeadline;
		}

		@Override
		public SearchResponse<AccommodationDocument> get(long timeout, TimeUnit unit)
			throws InterruptedException, ExecutionException, TimeoutException {
			if (pastDeadline) {
				throw new TimeoutException();
			}
			return super.get(timeout, unit);
		}

		@Override
		public boolean cancel(boolean mayInterruptIfRunning) {
			cancelled = true;
			throw new NoSuchElementException();
		}
	}
}
