-- V56__add_promotion.sql
-- 쿠폰 이벤트의 화면 정보, 기간, 켜짐 여부와 날마다 여는 회차의 기본값
--  * 한 행이 이벤트 하나, start_date와 end_date는 이벤트를 여는 한국 날짜이고 두 날 포함
--  * 끝을 정하지 않는 상시 이벤트의 end_date는 9999-12-31
--  * issue_start_time과 issue_end_time은 날짜 없는 한국 시각, 다른 쿠폰 시각과 달리 UTC로 바꾸지 않음
--  * 값의 범위는 앱이 검사, DB 제약은 NOT NULL만
--  * 아직 회차(coupon)와 이어지지 않아 매일 여는 이벤트(daily_coupon_policy)는 그대로 동작
--  * 새 표만 만들므로 기존 쓰기를 막지 않음, 문장이 하나라 실패하면 표가 남지 않고 flyway repair 뒤 재실행
--  * 이전 바이너리는 이 표를 쓰지 않아 그대로 동작

CREATE TABLE promotion (
  id bigint NOT NULL AUTO_INCREMENT,
  name varchar(255) NOT NULL,
  coupon_name varchar(255) NOT NULL,
  description varchar(1000) NULL,
  image_url varchar(255) NULL,
  start_date date NOT NULL,
  end_date date NOT NULL,
  is_active tinyint(1) NOT NULL,
  display_order int NOT NULL,
  discount_type varchar(50) NOT NULL,
  discount_value int NOT NULL,
  max_discount_amount int NULL,
  min_payment_price int NULL,
  total_quantity int NOT NULL,
  issue_start_time time NOT NULL,
  issue_end_time time NOT NULL,
  usable_days int NOT NULL,
  created_at datetime(6) NOT NULL,
  updated_at datetime(6) NOT NULL,
  created_by bigint NULL,
  updated_by bigint NULL,
  PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
