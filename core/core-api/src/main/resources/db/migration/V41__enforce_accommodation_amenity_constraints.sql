-- 숙소 편의시설에 코드가 지키는 규칙을 스키마 제약으로 고정
-- 숙소·코드·개수 필수, 개수 1 이상, 숙소마다 코드 하나
-- 2026-12-17 로컬 운영 사본(편의시설 11,069,569건)에서 위반은 0건
-- 지금 코드는 이 규칙을 어기는 행을 만들지 않으므로 이전 바이너리도 그대로 동작

-- 중간에 끊겨도 처음부터 다시 실행할 수 있게 외래 키는 지우지 않고, 다시 실행할 수 없는 변경은 마지막 ALTER 하나에 모음
-- NOT NULL은 외래 키 열이 있어 CHECK 추가(테이블 복사)와 나눠 INPLACE로 먼저 바꿈
ALTER TABLE accommodation_amenity
  MODIFY accommodation_id bigint NOT NULL,
  MODIFY amenity_code varchar(50) NOT NULL,
  MODIFY count int NOT NULL,
  ALGORITHM = INPLACE;

-- 새 유일 키가 accommodation_id로 시작해 숙소 외래 키의 인덱스를 겸하므로 원래 인덱스는 삭제
ALTER TABLE accommodation_amenity
  DROP KEY FK_accommodation_amenity_accommodation_id,
  ADD UNIQUE KEY uk_accommodation_amenity_code (accommodation_id, amenity_code),
  ADD CONSTRAINT chk_accommodation_amenity_count CHECK (count >= 1);
