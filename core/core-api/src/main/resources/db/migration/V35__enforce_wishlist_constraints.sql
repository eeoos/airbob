-- V35__enforce_wishlist_constraints.sql
-- 위시리스트 두 테이블에 코드가 지키는 규칙을 스키마 제약으로 고정
-- 회원·생성 시각 필수, 목록 상태는 ACTIVE·DELETED만, 연결의 목록·숙소·생성 시각 필수
-- 규칙을 어기는 옛 행은 백업 없이 먼저 삭제(옛 데이터는 리팩터링 뒤 다시 적재, 2026-12-11 사용자 결정)
-- 지금 코드는 이 규칙을 어기는 행을 만들지 않으므로 이전 바이너리도 그대로 동작
-- 열의 정렬 규칙(utf8mb4_0900_ai_ci)은 대소문자를 무시하므로 상태는 바이너리 정렬로 비교(active 같은 값도 정리·거절)
DELETE FROM wishlist_accommodation
WHERE wishlist_id IS NULL
   OR accommodation_id IS NULL
   OR created_at IS NULL
   OR wishlist_id IN (
     SELECT id FROM wishlist
     WHERE member_id IS NULL OR created_at IS NULL OR status COLLATE utf8mb4_0900_bin NOT IN ('ACTIVE', 'DELETED')
   );

DELETE FROM wishlist
WHERE member_id IS NULL OR created_at IS NULL OR status COLLATE utf8mb4_0900_bin NOT IN ('ACTIVE', 'DELETED');

-- 외래 키가 걸린 열은 NULL 허용을 바꿀 수 없어 외래 키를 지웠다가 같은 이름으로 다시 검
ALTER TABLE wishlist_accommodation
  DROP FOREIGN KEY FK_wishlist_accommodation_wishlist_id,
  DROP FOREIGN KEY FK_wishlist_accommodation_accommodation_id;

ALTER TABLE wishlist
  DROP FOREIGN KEY FK_wishlist_member_id;

ALTER TABLE wishlist
  MODIFY member_id bigint NOT NULL,
  MODIFY created_at datetime(6) NOT NULL,
  ADD CONSTRAINT chk_wishlist_status CHECK (status COLLATE utf8mb4_0900_bin IN ('ACTIVE', 'DELETED')),
  ADD CONSTRAINT FK_wishlist_member_id FOREIGN KEY (member_id) REFERENCES member (id);

ALTER TABLE wishlist_accommodation
  MODIFY wishlist_id bigint NOT NULL,
  MODIFY accommodation_id bigint NOT NULL,
  MODIFY created_at datetime(6) NOT NULL,
  ADD CONSTRAINT FK_wishlist_accommodation_accommodation_id FOREIGN KEY (accommodation_id) REFERENCES accommodation (id),
  ADD CONSTRAINT FK_wishlist_accommodation_wishlist_id FOREIGN KEY (wishlist_id) REFERENCES wishlist (id);
