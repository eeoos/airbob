package kr.kro.airbob.core.domain.search.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.times;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import kr.kro.airbob.core.domain.search.AccommodationSearchVersionWriter;
import kr.kro.airbob.core.domain.search.messaging.event.AccommodationSearchRefreshRequestedV1;
import kr.kro.airbob.core.domain.search.messaging.outbox.OutboxAccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.support.messaging.outbox.application.OutboxWriter;

@ExtendWith(MockitoExtension.class)
@DisplayName("숙소 검색 refresh 발행 계약")
class AccommodationSearchRefreshPublisherTest {

	private static final UUID ACCOMMODATION_UID = UUID.fromString("109cc081-b87d-4502-9a5e-7d7b65993056");

	@Mock
	private OutboxWriter outboxWriter;
	@Mock
	private AccommodationSearchVersionWriter versionWriter;

	@Test
	@DisplayName("도메인은 협소한 포트로 단일 refresh 이벤트를 outbox에 추가하고 그 숙소의 검색 번호를 커밋 직전에 올리게 한다")
	void appendsOneVersionedRefreshEvent() {
		AccommodationSearchRefreshPublisher publisher = new OutboxAccommodationSearchRefreshPublisher(outboxWriter,
			versionWriter);
		given(versionWriter.increaseBeforeCommit(ACCOMMODATION_UID)).willReturn(true);

		publisher.requestRefresh(ACCOMMODATION_UID);

		then(outboxWriter).should().append(argThat(event -> {
			AccommodationSearchRefreshRequestedV1 refresh = (AccommodationSearchRefreshRequestedV1)event;
			assertThat(refresh.accommodationUid()).isEqualTo(ACCOMMODATION_UID);
			assertThat(refresh.aggregateId()).isEqualTo(ACCOMMODATION_UID.toString());
			assertThat(refresh.partitionKey()).isEqualTo(ACCOMMODATION_UID.toString());
			assertThat(refresh.descriptor().destination()).isEqualTo("ACCOMMODATION_INDEX.events");
			assertThat(refresh.descriptor().aggregateType()).isEqualTo("ACCOMMODATION");
			assertThat(refresh.descriptor().eventType())
				.isEqualTo("ACCOMMODATION_SEARCH_REFRESH_REQUESTED");
			assertThat(refresh.descriptor().eventVersion()).isEqualTo("1");
			return true;
		}));
		then(versionWriter).should().increaseBeforeCommit(ACCOMMODATION_UID);
	}

	@Test
	@DisplayName("한 트랜잭션에서 같은 숙소를 다시 요청하면 번호 예약만 하고 이벤트는 더 남기지 않는다")
	void appendsOnlyTheFirstRequestOfTheTransaction() {
		AccommodationSearchRefreshPublisher publisher = new OutboxAccommodationSearchRefreshPublisher(outboxWriter,
			versionWriter);
		given(versionWriter.increaseBeforeCommit(ACCOMMODATION_UID)).willReturn(true, false);

		publisher.requestRefresh(ACCOMMODATION_UID);
		publisher.requestRefresh(ACCOMMODATION_UID);

		then(outboxWriter).should(times(1)).append(any());
		then(versionWriter).should(times(2)).increaseBeforeCommit(ACCOMMODATION_UID);
	}
}
