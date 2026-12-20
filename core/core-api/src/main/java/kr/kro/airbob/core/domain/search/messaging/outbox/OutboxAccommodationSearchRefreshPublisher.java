package kr.kro.airbob.core.domain.search.messaging.outbox;

import java.util.UUID;

import org.springframework.stereotype.Component;

import kr.kro.airbob.core.domain.search.AccommodationSearchVersionWriter;
import kr.kro.airbob.core.domain.search.messaging.AccommodationSearchRefreshPublisher;
import kr.kro.airbob.core.domain.search.messaging.event.AccommodationSearchRefreshRequestedV1;
import kr.kro.airbob.core.support.messaging.outbox.application.OutboxWriter;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 검색 갱신 요청을 지금 트랜잭션의 outbox에 넣고, 커밋 직전에 그 숙소의 검색 번호를 올림
 * 한 트랜잭션에서 같은 숙소를 여러 번 요청해도 이벤트와 번호는 하나
 */
@Component
@RequiredArgsConstructor
public class OutboxAccommodationSearchRefreshPublisher
	implements AccommodationSearchRefreshPublisher {

	private final OutboxWriter outboxWriter;
	private final AccommodationSearchVersionWriter versionWriter;

	@Override
	public void requestRefresh(UUID accommodationUid) {
		if (versionWriter.increaseBeforeCommit(accommodationUid)) {
			outboxWriter.append(new AccommodationSearchRefreshRequestedV1(accommodationUid));
		}
	}
}
