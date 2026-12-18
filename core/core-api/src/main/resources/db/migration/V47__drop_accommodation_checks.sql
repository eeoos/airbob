-- V47__drop_accommodation_checks.sql
-- V40에서 넣은 숙소 상태·요금·체크인아웃 시각·게시 조건 CHECK 삭제
--  * 스키마 제약은 NOT NULL·유일 키·외래 키만, 값 규칙(허용 값·범위·열 사이 조건)은 코드가 지킴
--  * ALGORITHM=INSTANT 명시: 테이블을 다시 쓰지 않는 메타데이터 변경, 즉시 삭제가 안 되는 상태면 오류로 마이그레이션 실패
--  * 다시 실행할 수 없는 문장이 하나뿐이라 실패 뒤 flyway repair와 재실행으로 충분
--  * 상태: 엔티티의 enum(DRAFT·PUBLISHED·UNPUBLISHED·DELETED)만 씀
--  * 요금(1~10,000,000)·체크아웃이 체크인보다 늦지 않음·게시에 필요한 값: 숙소 요청 검증과 게시 검증

ALTER TABLE accommodation
  DROP CHECK chk_accommodation_status,
  DROP CHECK chk_accommodation_base_price,
  DROP CHECK chk_accommodation_stay_times,
  DROP CHECK chk_accommodation_published,
  ALGORITHM = INSTANT;
