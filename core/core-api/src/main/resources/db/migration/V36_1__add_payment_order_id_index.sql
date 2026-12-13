-- V37이 겹치는 옛 결제 행을 정리하기 전에 주문 ID(order_id)에 거는 일반 인덱스
-- 이 인덱스가 없으면 V37의 자기 조인 DELETE가 결제 행마다 더 작은 ID 범위를 다시 훑어 행 수의 제곱에 비례해 걸림
-- (2026-12-12 운영 배포가 V37에서 끝나지 않아 6시간 제한으로 취소됨)
-- 이 인덱스가 있으면 같은 주문 ID의 행을 인덱스로 바로 찾음, V37이 유일 키를 건 뒤에는 겹치는 인덱스라 V38에서 삭제

-- V37보다 앞 버전으로 끼워 넣음: V37은 이미 main에 있어 고칠 수 없고 운영에서는 성공한 적이 없어 V36.1 → V37 순서로 적용됨
-- V37을 이미 적용한 DB는 Flyway 검증이 이 파일을 순서를 벗어난 미적용 마이그레이션으로 보고 실패함
-- 버려도 되는 DB는 새로 만들고, 데이터를 남길 DB는 Flyway를 한 번 -outOfOrder=true로 돌림(V36.1 뒤 V38까지 적용, 이후 기본 설정으로 검증 통과)

-- ALGORITHM=INPLACE로 고정해 MySQL이 테이블 복사로 바꾸지 않음, OCI 배포는 Flyway 전에 앱을 멈춤
ALTER TABLE payment
  ADD INDEX idx_payment_order_id (order_id),
  ALGORITHM = INPLACE,
  LOCK = NONE;
