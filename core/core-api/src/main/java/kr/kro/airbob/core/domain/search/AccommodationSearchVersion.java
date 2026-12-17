package kr.kro.airbob.core.domain.search;

import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 숙소 검색 문서의 순서 번호
 * 숙소를 바꾸고 검색 갱신을 요청한 트랜잭션이 커밋 직전에 하나 올림
 * 색인은 이 번호를 Elasticsearch 외부 버전으로 써서 옛 스냅샷이 새 문서를 덮거나 지운 문서를 되살리지 않게 함
 */
@Entity
@Table(name = "accommodation_search_version")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccommodationSearchVersion {

	@Id
	@JdbcTypeCode(SqlTypes.BINARY)
	@Column(name = "accommodation_uid", columnDefinition = "BINARY(16)")
	private UUID accommodationUid;

	@Column(nullable = false)
	private long version;
}
