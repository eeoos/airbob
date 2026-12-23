-- V52__add_coupon_issue_saving.sql
-- 확정된 쿠폰 발급을 Kafka 소비자가 묶음으로 저장하는 경로의 스키마
--  * member_coupon: 발급 번호와 확정 시각
--    - 옛 발급 경로가 전환 전까지 두 열 없이 INSERT하므로 NULL 허용, NOT NULL은 기존 행을 채운 뒤
--    - 같은 캠페인의 같은 번호는 유일 키가 거절, NULL끼리는 겹치지 않아 번호 없는 옛 행은 그대로
--    - 열 추가는 INSTANT, 유일 키 생성은 표를 읽지만 쓰기를 막지 않음(INPLACE, LOCK=NONE)
--  * coupon_issue_quarantine: 저장할 수 없어 격리한 발급
--    - 없는 회원·캠페인의 발급도 담으므로 외래 키 없음
--    - 확정 시각까지 같아야 같은 발급, 다시 격리돼도 같은 행을 씀
--  * coupon_saved_count: 캠페인별로 저장된 발급 수
--    - 쿠폰 행에 두면 INSERT의 외래 키 확인이 잡은 공유 잠금 위에서 소비자 둘이 같은 행을 갱신해 교착
--  * coupon_issue_outage: 쿠폰 Redis 연결 장애의 시작 시각, 늘 id 1인 한 행이라 앱이 여러 대여도 장애마다 한 번만 남음
--  * 시각은 모두 UTC
--  * 문장마다 따로 커밋되므로 중간 실패 뒤에는 앞 문장이 만든 열·키·표를 지우고 flyway repair·재실행
--  * 이전 바이너리는 새 열과 표를 쓰지 않아 그대로 동작

ALTER TABLE member_coupon
  ADD COLUMN issue_number int NULL,
  ADD COLUMN issued_at datetime(6) NULL,
  ALGORITHM = INSTANT;

ALTER TABLE member_coupon
  ADD CONSTRAINT uk_member_coupon_issue_number UNIQUE (coupon_id, issue_number),
  ALGORITHM = INPLACE, LOCK = NONE;

CREATE TABLE coupon_issue_quarantine (
  id bigint NOT NULL AUTO_INCREMENT,
  coupon_id bigint NOT NULL,
  member_id bigint NOT NULL,
  issue_number int NOT NULL,
  issued_at datetime(6) NOT NULL,
  cause varchar(30) NOT NULL,
  status varchar(30) NOT NULL,
  cancel_reason varchar(200) NULL,
  quarantined_at datetime(6) NOT NULL,
  next_publish_at datetime(6) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_coupon_issue_quarantine_issue (member_id, coupon_id, issued_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE coupon_saved_count (
  coupon_id bigint NOT NULL,
  saved_count int NOT NULL,
  PRIMARY KEY (coupon_id),
  CONSTRAINT fk_coupon_saved_count_coupon FOREIGN KEY (coupon_id) REFERENCES coupon (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE coupon_issue_outage (
  id tinyint NOT NULL,
  started_at datetime(6) NOT NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
