-- V48__drop_accommodation_amenity_check.sql
-- V41에서 넣은 편의시설 개수 CHECK 삭제
--  * 스키마 제약은 NOT NULL·유일 키·외래 키만, 값 규칙(허용 값·범위·열 사이 조건)은 코드가 지킴
--  * ALGORITHM=INSTANT 명시: 테이블을 다시 쓰지 않는 메타데이터 변경, 즉시 삭제가 안 되는 상태면 오류로 마이그레이션 실패
--  * ALTER 커밋 전 실패면 flyway repair와 재실행으로 충분, ALTER 뒤 Flyway 이력 기록만 실패했으면 제약과 이력을 먼저 대조
--  * 개수 1 이상: 편의시설 요청 검증

ALTER TABLE accommodation_amenity
  DROP CHECK chk_accommodation_amenity_count,
  ALGORITHM = INSTANT;
