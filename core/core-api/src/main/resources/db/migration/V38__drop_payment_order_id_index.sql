-- V36.1에서 V37의 옛 결제 정리용으로 건 주문 ID 일반 인덱스 삭제
-- V37의 유일 키 uk_payment_order_id가 같은 열의 인덱스라 주문 ID 조회는 그 키를 탐
-- ALGORITHM=INPLACE: 보조 인덱스 삭제는 테이블을 다시 쓰지 않는 변경
ALTER TABLE payment
  DROP INDEX idx_payment_order_id,
  ALGORITHM = INPLACE,
  LOCK = NONE;
