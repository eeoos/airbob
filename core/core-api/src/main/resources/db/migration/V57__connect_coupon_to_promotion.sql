-- V57__connect_coupon_to_promotion.sql
-- 쿠폰을 이벤트(promotion)의 회차로 변경, 한 행이 한 이벤트의 한국 날짜 하루
--  * promotion_id와 event_date가 필수라 이벤트 없는 일반 캠페인은 더 없음
--  * 이벤트마다 하루에 회차 하나를 (promotion_id, event_date) 유일 키가 보장, 다른 이벤트끼리는 같은 날짜 허용
--  * 이벤트 하나의 기본값이던 daily_coupon_policy는 이벤트마다의 값(promotion)이 대신하므로 삭제
--  * 옛 쿠폰은 이어 줄 이벤트가 없음, 예약 견적과 보유 쿠폰이 참조하므로 여기서 지우지 않고 남아 있으면 실패
--  * coupon 변경을 한 문장으로 묶어 실패하면 표가 바뀌지 않음, 옛 쿠폰을 정리하고 flyway repair 뒤 재실행
--  * 문장마다 따로 커밋되므로 DROP TABLE만 실패하면 coupon의 변경을 되돌리고 flyway repair·재실행
--  * 표를 다시 쓰는 동안 coupon 쓰기를 막음, 옛 쿠폰이 없어야 적용되므로 빈 표에서만 실행
--  * 이전 바이너리는 쿠폰을 만들거나 이벤트 기본값을 읽지 못하므로 함께 띄우지 않음

ALTER TABLE coupon
  ADD COLUMN promotion_id bigint NOT NULL AFTER id,
  MODIFY COLUMN event_date date NOT NULL,
  DROP INDEX uk_coupon_event_date,
  ADD CONSTRAINT uk_coupon_promotion_event_date UNIQUE (promotion_id, event_date),
  ADD CONSTRAINT fk_coupon_promotion FOREIGN KEY (promotion_id) REFERENCES promotion (id);

DROP TABLE daily_coupon_policy;
