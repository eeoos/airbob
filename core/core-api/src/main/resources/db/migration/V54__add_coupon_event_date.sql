-- V54__add_coupon_event_date.sql
-- 매일 여는 이벤트의 캠페인을 구분하는 한국 날짜
--  * event_date가 NULL이면 이벤트가 아닌 일반 캠페인, 기존 행은 모두 NULL
--  * 한 이벤트 날짜에 캠페인 하나를 유일 키가 보장, NULL끼리는 겹치지 않아 일반 캠페인은 제한 없음
--  * 열 추가는 INSTANT, 유일 키 생성은 표를 읽지만 쓰기를 막지 않음(INPLACE, LOCK=NONE)
--  * 문장마다 따로 커밋되므로 유일 키 생성이 실패하면 event_date 열을 지우고 flyway repair·재실행
--  * 이전 바이너리는 새 열을 쓰지 않아 그대로 동작, 그 바이너리가 만드는 캠페인은 일반 캠페인

ALTER TABLE coupon
  ADD COLUMN event_date date NULL,
  ALGORITHM = INSTANT;

ALTER TABLE coupon
  ADD CONSTRAINT uk_coupon_event_date UNIQUE (event_date),
  ALGORITHM = INPLACE, LOCK = NONE;
