-- V55__add_daily_coupon_policy.sql
-- 매일 여는 이벤트의 켜짐 여부와 캠페인을 만들 때 쓰는 기본값
--  * 늘 id 1인 한 행, 앱은 이 행을 고치기만 하고 만들거나 지우지 않음
--  * 처음에는 꺼져 있고 관리자가 켜야 시작
--  * issue_start_time과 issue_end_time은 날짜 없는 한국 시각, 다른 쿠폰 시각과 달리 UTC로 바꾸지 않음
--  * name은 캠페인 이름의 255자에서 앞에 붙는 날짜("12월 31일 ", 최대 8자)를 뺀 길이
--  * 문장마다 따로 커밋되므로 INSERT가 실패하면 표를 지우고 flyway repair·재실행
--  * 이전 바이너리는 이 표를 쓰지 않아 그대로 동작

CREATE TABLE daily_coupon_policy (
  id bigint NOT NULL,
  enabled tinyint(1) NOT NULL,
  name varchar(247) NOT NULL,
  discount_type varchar(50) NOT NULL,
  discount_value int NOT NULL,
  max_discount_amount int NOT NULL,
  min_payment_price int NOT NULL,
  total_quantity int NOT NULL,
  issue_start_time time NOT NULL,
  issue_end_time time NOT NULL,
  created_at datetime(6) NOT NULL,
  updated_at datetime(6) NOT NULL,
  created_by bigint NULL,
  updated_by bigint NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

INSERT INTO daily_coupon_policy (id, enabled, name, discount_type, discount_value, max_discount_amount,
  min_payment_price, total_quantity, issue_start_time, issue_end_time, created_at, updated_at)
VALUES (1, 0, '고객 감사 선착순 쿠폰', 'PERCENTAGE', 10, 20000,
  50000, 100, '12:00:00', '23:59:59', UTC_TIMESTAMP(6), UTC_TIMESTAMP(6));
