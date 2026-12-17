-- 숙소 사진·주소·인원 정책에 코드가 지키는 규칙을 스키마 제약으로 고정
-- 사진: 숙소·파일 주소·등록 시각 필수(사진 30장은 숙소 행 잠금이 지킴)
-- 주소: 나라·도시·도로명·우편번호·좌표 필수
-- 인원 정책: 세 값 필수, 최대 인원 1 이상, 유아·반려동물 0 이상
-- 옛 행 중 채울 수 있는 사진 등록 시각(수정 시각)만 채움
-- 2026-12-17 로컬 운영 사본(사진 4,530,735건, 주소·인원 정책 각 730,529건)에서 그 밖의 위반은 0건
-- 지금 코드는 이 규칙을 어기는 행을 만들지 않으므로 이전 바이너리도 그대로 동작
UPDATE accommodation_image SET created_at = updated_at WHERE created_at IS NULL;

-- 중간에 끊겨도 처음부터 다시 실행할 수 있게 다시 실행할 수 없는 변경은 마지막 ALTER 하나에 모음
ALTER TABLE accommodation_image
  MODIFY accommodation_id bigint NOT NULL,
  MODIFY created_at datetime(6) NOT NULL,
  MODIFY image_url varchar(255) NOT NULL,
  ALGORITHM = INPLACE;

ALTER TABLE address
  MODIFY latitude double NOT NULL,
  MODIFY longitude double NOT NULL,
  MODIFY postal_code varchar(12) NOT NULL,
  MODIFY city varchar(255) NOT NULL,
  MODIFY country varchar(255) NOT NULL,
  MODIFY street varchar(255) NOT NULL,
  ALGORITHM = INPLACE;

ALTER TABLE occupancy_policy
  MODIFY infant_occupancy int NOT NULL,
  MODIFY max_occupancy int NOT NULL,
  MODIFY pet_occupancy int NOT NULL,
  ALGORITHM = INPLACE;

ALTER TABLE occupancy_policy
  ADD CONSTRAINT chk_occupancy_policy_counts
    CHECK (max_occupancy >= 1 AND infant_occupancy >= 0 AND pet_occupancy >= 0);
