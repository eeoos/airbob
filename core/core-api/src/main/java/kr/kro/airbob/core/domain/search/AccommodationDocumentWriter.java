package kr.kro.airbob.core.domain.search;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

import org.springframework.data.elasticsearch.VersionConflictException;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.query.IndexQueryBuilder;
import org.springframework.stereotype.Component;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch._types.ElasticsearchException;
import co.elastic.clients.elasticsearch._types.VersionType;
import lombok.RequiredArgsConstructor;

/**
 * 숙소 검색 문서 저장·삭제 구현 컴포넌트
 * 문서 ID는 숙소 UID 문자열, 버전은 검색 번호(외부 버전, 같거나 큰 번호만 씀)
 * 더 큰 번호의 문서나 삭제 기록이 있으면 쓰지 않고 false
 * 삭제 기록은 index.gc_deletes(기본 60초) 동안만 남으므로 그보다 늦게 끝난 옛 저장은 지운 문서를 되살릴 수 있음
 * 쓴 뒤 색인을 새로 고쳐 바로 검색되게 함(Spring Data 저장소를 쓸 때와 같음)
 */
@Component
@RequiredArgsConstructor
public class AccommodationDocumentWriter {

	private static final int CONFLICT = 409;
	private static final int NOT_FOUND = 404;

	private final ElasticsearchOperations operations;
	private final ElasticsearchClient client;

	public boolean save(AccommodationDocument document, long version) {
		try {
			operations.index(new IndexQueryBuilder()
				.withId(document.id())
				.withObject(document)
				.withVersion(version)
				.build(), operations.getIndexCoordinatesFor(AccommodationDocument.class));
		} catch (VersionConflictException exception) {
			return false;
		}
		refresh();
		return true;
	}

	public boolean delete(UUID accommodationUid, long version) {
		String index = operations.getIndexCoordinatesFor(AccommodationDocument.class).getIndexName();
		try {
			client.delete(request -> request
				.index(index)
				.id(accommodationUid.toString())
				.version(version)
				.versionType(VersionType.ExternalGte));
		} catch (ElasticsearchException exception) {
			if (exception.status() == CONFLICT) {
				return false;
			}
			if (exception.status() != NOT_FOUND) {
				throw exception;
			}
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
		refresh();
		return true;
	}

	private void refresh() {
		operations.indexOps(AccommodationDocument.class).refresh();
	}
}
