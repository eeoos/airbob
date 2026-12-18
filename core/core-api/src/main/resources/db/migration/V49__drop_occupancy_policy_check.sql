-- V49__drop_occupancy_policy_check.sql
-- V42에서 넣은 인원 정책 CHECK 삭제
--  * 스키마 제약은 NOT NULL·유일 키·외래 키만, 값 규칙(허용 값·범위·열 사이 조건)은 코드가 지킴
--  * ALGORITHM=INSTANT 명시: 테이블을 다시 쓰지 않는 메타데이터 변경, 즉시 삭제가 안 되는 상태면 오류로 마이그레이션 실패
--  * 다시 실행할 수 없는 문장이 하나뿐이라 실패 뒤 flyway repair와 재실행으로 충분
--  * 최대 인원 1 이상·유아·반려동물 0 이상: 인원 정책 요청 검증

ALTER TABLE occupancy_policy
  DROP CHECK chk_occupancy_policy_counts,
  ALGORITHM = INSTANT;
