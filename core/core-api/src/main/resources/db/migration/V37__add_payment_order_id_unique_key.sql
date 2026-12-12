-- 결제 한 건의 업무 식별자인 주문 ID(order_id)를 DB가 유일하게 지킴
-- 예약 하나에 결제 행 하나(reservation_id 유일)이고 주문 ID는 그 예약의 UID라, 같은 테이블의 payment_key·reservation_id처럼 유일 키
-- 주문 ID 결제 조회(GET /api/v1/payments/orders/{orderId})가 전체 스캔 대신 이 키를 탐

-- 같은 주문 ID의 옛 결제 행은 가장 작은 ID 하나만 남기고 백업 없이 삭제
-- 지금 코드는 결제 확인 때 주문 ID가 예약 UID와 같은지 검사해 겹치는 행을 만들지 않으므로 지워지는 것은 옛 데이터뿐(재적재 대상)
-- payment를 참조하는 외래 키는 없음
-- payment_transaction의 payment_id는 외래 키 없는 논리 참조라, 지운 옛 결제를 가리키는 원장 행은 그대로 남음
DELETE duplicated
FROM payment duplicated
  JOIN payment kept ON kept.order_id = duplicated.order_id AND kept.id < duplicated.id;

-- ALGORITHM=INPLACE로 고정해 MySQL이 테이블 복사로 바꾸지 않음, OCI 배포는 Flyway 전에 앱을 멈춤
ALTER TABLE payment
  ADD CONSTRAINT uk_payment_order_id UNIQUE (order_id),
  ALGORITHM = INPLACE,
  LOCK = NONE;
