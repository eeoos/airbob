-- 숙소 검색 문서의 순서 번호
-- 숙소를 바꾸고 검색 갱신을 요청한 트랜잭션이 커밋 직전에 하나 올림(없으면 1로 만듦)
-- 색인은 스냅샷과 같은 시점의 번호를 Elasticsearch 외부 버전(external_gte)으로 써서 늦은 색인이 새 문서를 덮지 않고, 삭제 기록이 남아 있는 동안(index.gc_deletes) 지운 문서를 되살리지 않음
-- 숙소 행을 참조하는 외래 키를 두지 않음: 외래 키 검사가 숙소 행에 공유 잠금을 걸어 숙소 행 → 번호 행 잠금 순서가 뒤집힘
-- 이전 바이너리는 이 표를 쓰지 않아 그대로 동작
-- 단 이전 바이너리는 Elasticsearch 내부 버전으로 써서 문서 버전이 번호보다 높아질 수 있으므로(그러면 이벤트 색인이 건너뛰어질 수 있음), V43 뒤 이전 바이너리가 돌았다면 새 바이너리로 돌아온 뒤 전체 재색인
CREATE TABLE accommodation_search_version (
  accommodation_uid binary(16) NOT NULL,
  version bigint NOT NULL,
  PRIMARY KEY (accommodation_uid),
  CONSTRAINT chk_accommodation_search_version CHECK (version >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
