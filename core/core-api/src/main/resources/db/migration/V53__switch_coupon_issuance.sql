-- V53__switch_coupon_issuance.sql
-- 번호 없이 저장된 옛 발급을 새 발급 구조로 채우고 재고 행 삭제
--  * member_coupon: 캠페인마다 받은 순서(created_at, 같으면 id)로 1부터 번호, 확정 시각은 받은 시각
--    - 모든 행을 채운 뒤 두 열을 NOT NULL로 바꿈, 표를 다시 쓰므로 행 수에 비례
--    - coupon_id 인덱스는 유일 키(coupon_id, issue_number)의 앞부분과 같아 삭제, 외래 키도 그 유일 키를 씀
--  * coupon_saved_count: 지금까지 저장된 발급 수, 발급한 적 없는 캠페인은 행 없음
--  * 총수량이 NULL인 옛 캠페인은 재고 준비 전으로 되돌림, 발급할 수 있는 수를 정할 수 없음
--    - 목록과 발급에서 빠지고 이미 받은 쿠폰은 그대로 쓸 수 있음
--  * coupon_issue_unit 삭제: 남은 재고는 총수량과 번호로 계산
--    - 이전 바이너리는 이 표가 없으면 발급과 재고 준비를 못 하므로 되돌릴 수 없음, 문제가 생기면 고쳐서 다시 배포
--  * 옛 앱을 모두 내린 뒤 적용, 적용한 뒤에는 쿠폰 Redis를 재건해야 발급이 열림
--  * 중간 실패 뒤에는 flyway repair와 재실행으로 충분, 마지막 문장 말고는 다시 실행해도 결과가 같음
--    - 다시 실행할 수 없는 인덱스 삭제는 맨 끝
--    - 인덱스 삭제 뒤 Flyway 이력 기록만 실패했으면 스키마와 이력을 먼저 대조

UPDATE member_coupon
  JOIN (
    SELECT id, ROW_NUMBER() OVER (PARTITION BY coupon_id ORDER BY created_at, id) AS issue_number
    FROM member_coupon
  ) AS numbered ON numbered.id = member_coupon.id
SET member_coupon.issue_number = numbered.issue_number,
  member_coupon.issued_at = member_coupon.created_at;

REPLACE INTO coupon_saved_count (coupon_id, saved_count)
SELECT coupon_id, COUNT(*)
FROM member_coupon
GROUP BY coupon_id;

UPDATE coupon
SET stock_prepared_at = NULL
WHERE total_quantity IS NULL;

ALTER TABLE member_coupon
  MODIFY issue_number int NOT NULL,
  MODIFY issued_at datetime(6) NOT NULL;

DROP TABLE IF EXISTS coupon_issue_unit;

ALTER TABLE member_coupon
  DROP INDEX idx_member_coupon_coupon_id;
