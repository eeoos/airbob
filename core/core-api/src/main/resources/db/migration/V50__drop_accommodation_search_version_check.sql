-- V50__drop_accommodation_search_version_check.sql
-- V43에서 넣은 검색 순서 번호 CHECK 삭제
--  * 스키마 제약은 NOT NULL·유일 키·외래 키만, 값 규칙(허용 값·범위·열 사이 조건)은 코드가 지킴
--  * ALGORITHM=INSTANT 명시: 테이블을 다시 쓰지 않는 메타데이터 변경, 즉시 삭제가 안 되는 상태면 오류로 마이그레이션 실패
--  * ALTER 커밋 전 실패면 flyway repair와 재실행으로 충분, ALTER 뒤 Flyway 이력 기록만 실패했으면 제약과 이력을 먼저 대조
--  * 번호 1 이상: 처음 1로 만들고 1씩 올리는 쓰기 쿼리만 씀

ALTER TABLE accommodation_search_version
  DROP CHECK chk_accommodation_search_version,
  ALGORITHM = INSTANT;
