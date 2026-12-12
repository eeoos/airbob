-- 결제 한 건의 업무 식별자인 주문 ID(order_id)를 DB가 유일하게 지킴
-- 예약 하나에 결제 행 하나(reservation_id 유일)이고 주문 ID는 그 예약의 UID라, 같은 테이블의 payment_key·reservation_id처럼 유일 키
-- 주문 ID 결제 조회(GET /api/v1/payments/orders/{orderId})가 전체 스캔 대신 이 키를 탐
-- 겹치는 옛 주문 ID가 있으면 지우지 않고 실패(옛 데이터는 재적재 대상이라 확인 뒤 지움)
-- ALGORITHM=INPLACE로 고정해 MySQL이 테이블 복사로 바꾸지 않음, OCI 배포는 Flyway 전에 앱을 멈춤
ALTER TABLE payment
  ADD CONSTRAINT uk_payment_order_id UNIQUE (order_id),
  ALGORITHM = INPLACE,
  LOCK = NONE;
