-- 숙소에 코드가 지키는 규칙을 스키마 제약으로 고정(편의시설은 V41, 사진·주소·인원 정책은 V42)
-- 상태 넷(대소문자까지), 1박 요금 1원~10,000,000원, 통화·생성 시각 필수, 체크아웃 시간은 체크인 시간보다 늦지 않음
-- 게시 숙소는 이름·설명·유형·요금·주소·인원 정책·시간대 필수, 주소와 인원 정책은 숙소 하나만 가짐
-- 이름·설명 길이는 Java와 MySQL이 이모지 길이를 다르게 세므로 제약에 넣지 않음
-- 옛 행 중 채울 수 있는 통화(초안 기본값 KRW)와 생성 시각(수정 시각)만 채움
-- 2026-12-17 로컬 운영 사본(숙소 730,530건)에서 그 밖의 위반은 0건
-- 지금 코드는 이 규칙을 어기는 행을 만들지 않으므로 이전 바이너리도 그대로 동작
UPDATE accommodation SET currency = 'KRW' WHERE currency IS NULL;

UPDATE accommodation SET created_at = updated_at WHERE created_at IS NULL;

-- 중간에 끊겨도 처음부터 다시 실행할 수 있게 외래 키는 지우지 않고, 다시 실행할 수 없는 변경은 마지막 ALTER 하나에 모음
-- NOT NULL은 CHECK 추가(테이블 복사)와 나눠 INPLACE로 먼저 바꿈
ALTER TABLE accommodation
  MODIFY created_at datetime(6) NOT NULL,
  MODIFY currency varchar(3) NOT NULL,
  ALGORITHM = INPLACE;

-- 주소·인원 정책 유일 키가 각 외래 키의 인덱스를 겸하므로 원래 인덱스는 삭제
-- 열의 정렬 규칙(utf8mb4_0900_ai_ci)은 대소문자를 무시하므로 상태는 바이너리 정렬로 비교
-- 요금 CHECK는 NULL(요금을 아직 정하지 않은 초안)을 통과시키고, 게시 숙소의 요금은 게시 CHECK가 필수로 요구
ALTER TABLE accommodation
  DROP KEY FK_accommodation_address_id,
  DROP KEY FK_accommodation_occupancy_policy_id,
  ADD UNIQUE KEY uk_accommodation_address (address_id),
  ADD UNIQUE KEY uk_accommodation_occupancy_policy (occupancy_policy_id),
  ADD CONSTRAINT chk_accommodation_status
    CHECK (status COLLATE utf8mb4_0900_bin IN ('DRAFT', 'PUBLISHED', 'UNPUBLISHED', 'DELETED')),
  ADD CONSTRAINT chk_accommodation_base_price CHECK (base_price BETWEEN 1 AND 10000000),
  ADD CONSTRAINT chk_accommodation_stay_times CHECK (check_out_time <= check_in_time),
  ADD CONSTRAINT chk_accommodation_published CHECK (
    status <> 'PUBLISHED'
    OR (name IS NOT NULL AND description IS NOT NULL AND type IS NOT NULL AND base_price IS NOT NULL
      AND address_id IS NOT NULL AND occupancy_policy_id IS NOT NULL AND time_zone_id IS NOT NULL));
