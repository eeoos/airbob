-- V36__drop_wishlist_denormalized_columns.sql
-- V3에서 넣은 위시리스트 반정규화 열 두 개 삭제
--  * accommodation_count, representative_accommodation_id: #300부터 숙소 수·표지를 조회 때 게시된 숙소 기준으로 계산해 읽고 쓰는 코드 없음
--  * #300 이후 바이너리의 엔티티는 두 열을 매핑하지 않아 V36 뒤 이전 바이너리로 다시 띄워도 ddl-auto: validate 통과
--  * ALGORITHM=INSTANT 명시: 테이블을 다시 쓰지 않는 메타데이터 변경, 즉시 삭제가 안 되는 상태면 오류로 마이그레이션 실패

ALTER TABLE wishlist
  DROP COLUMN accommodation_count,
  DROP COLUMN representative_accommodation_id,
  ALGORITHM = INSTANT;
