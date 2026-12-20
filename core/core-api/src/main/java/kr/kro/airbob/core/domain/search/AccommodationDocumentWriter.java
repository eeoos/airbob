package kr.kro.airbob.core.domain.search;

import org.springframework.data.elasticsearch.VersionConflictException;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.query.IndexQueryBuilder;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

/**
 * 숙소 검색 문서 저장 구현 컴포넌트
 * 문서 ID는 숙소 UID 문자열, 버전은 검색 번호(외부 버전, 같거나 큰 번호만 씀)
 * 더 큰 번호의 문서가 있으면 쓰지 않고 false
 * 게시 중단·삭제도 지우지 않고 숨김 문서로 덮어써, 번호가 시간 제한 없이 남아 늦게 끝난 옛 저장을 막음
 * 쓴 뒤 색인을 새로 고쳐 바로 검색되게 함(Spring Data 저장소를 쓸 때와 같음)
 */
@Component
@RequiredArgsConstructor
public class AccommodationDocumentWriter {

	private final ElasticsearchOperations operations;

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

	private void refresh() {
		operations.indexOps(AccommodationDocument.class).refresh();
	}
}
