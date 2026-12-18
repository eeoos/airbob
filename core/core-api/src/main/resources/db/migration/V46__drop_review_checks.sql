-- V46__drop_review_checks.sql
-- V39에서 넣은 리뷰 평점·상태 CHECK 삭제
--  * 스키마 제약은 NOT NULL·유일 키·외래 키만, 값 규칙(허용 값·범위·열 사이 조건)은 코드가 지킴
--  * ALGORITHM=INSTANT 명시: 테이블을 다시 쓰지 않는 메타데이터 변경, 즉시 삭제가 안 되는 상태면 오류로 마이그레이션 실패
--  * ALTER 커밋 전 실패면 flyway repair와 재실행으로 충분, ALTER 뒤 Flyway 이력 기록만 실패했으면 제약과 이력을 먼저 대조
--  * 평점: 작성·수정 요청의 1~5 검증
--  * 상태: 엔티티의 enum(PUBLISHED·DELETE)만 씀

ALTER TABLE review
  DROP CHECK chk_review_rating,
  DROP CHECK chk_review_status,
  ALGORITHM = INSTANT;
