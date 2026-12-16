-- 리뷰 두 테이블에 코드가 지키는 규칙을 스키마 제약으로 고정
-- 리뷰의 평점·본문·작성자·숙소·작성 시각과 사진의 리뷰·주소·등록 시각 필수, 평점 1~5, 상태는 PUBLISHED·DELETE만
-- 회원 한 명이 숙소 하나에 게시 리뷰 하나, 삭제한 리뷰는 몇 개든 남음
-- 규칙을 어기는 옛 행은 백업 없이 먼저 삭제(옛 데이터는 리팩터링 뒤 다시 적재, 2026-12-16 사용자 결정)
-- 지금 코드는 이 규칙을 어기는 행을 만들지 않으므로 이전 바이너리도 그대로 동작
-- 열의 정렬 규칙(utf8mb4_0900_ai_ci)은 대소문자를 무시하므로 상태는 바이너리 정렬로 비교(published 같은 값도 정리·거절)
DELETE FROM review_image
WHERE review_id IS NULL
   OR image_url IS NULL
   OR created_at IS NULL
   OR review_id IN (
     SELECT id FROM review
     WHERE rating IS NULL OR rating NOT BETWEEN 1 AND 5
        OR content IS NULL OR member_id IS NULL OR accommodation_id IS NULL OR created_at IS NULL
        OR status COLLATE utf8mb4_0900_bin NOT IN ('PUBLISHED', 'DELETE')
   );

DELETE FROM review
WHERE rating IS NULL OR rating NOT BETWEEN 1 AND 5
   OR content IS NULL OR member_id IS NULL OR accommodation_id IS NULL OR created_at IS NULL
   OR status COLLATE utf8mb4_0900_bin NOT IN ('PUBLISHED', 'DELETE');

-- 같은 회원·숙소의 게시 리뷰는 가장 작은 ID 하나만 남김
-- 자기 조인은 한 묶음의 행 수에 제곱으로 느려지므로 묶음마다 남길 ID를 한 번에 구해 조인
DELETE image
FROM review_image image
  JOIN review duplicated ON duplicated.id = image.review_id AND duplicated.status = 'PUBLISHED'
  JOIN (
    SELECT member_id, accommodation_id, MIN(id) AS id
    FROM review
    WHERE status = 'PUBLISHED'
    GROUP BY member_id, accommodation_id
    HAVING COUNT(*) > 1
  ) kept ON kept.member_id = duplicated.member_id
    AND kept.accommodation_id = duplicated.accommodation_id
    AND kept.id < duplicated.id;

DELETE duplicated
FROM review duplicated
  JOIN (
    SELECT member_id, accommodation_id, MIN(id) AS id
    FROM review
    WHERE status = 'PUBLISHED'
    GROUP BY member_id, accommodation_id
    HAVING COUNT(*) > 1
  ) kept ON kept.member_id = duplicated.member_id
    AND kept.accommodation_id = duplicated.accommodation_id
    AND kept.id < duplicated.id
WHERE duplicated.status = 'PUBLISHED';

-- 집계는 게시 리뷰에서 나오는 값이라 남은 리뷰로 다시 만듦, 게시 리뷰가 없는 숙소에는 행을 두지 않음
DELETE FROM accommodation_review_summary;

INSERT INTO accommodation_review_summary
  (accommodation_id, total_review_count, rating_sum, average_rating, created_at, updated_at)
SELECT accommodation_id, COUNT(*), SUM(rating), ROUND(SUM(rating) / COUNT(*), 2), NOW(6), NOW(6)
FROM review
WHERE status = 'PUBLISHED'
GROUP BY accommodation_id;

-- 외래 키가 걸린 열은 NULL 허용을 바꿀 수 없어 외래 키를 지웠다가 같은 이름으로 다시 검
ALTER TABLE review_image
  DROP FOREIGN KEY FK_review_image_review_id;

ALTER TABLE review
  DROP FOREIGN KEY FK_review_accommodation_id,
  DROP FOREIGN KEY FK_review_member_id;

-- MySQL에는 조건부 유일 키가 없어 게시 리뷰만 1, 나머지는 NULL인 식을 키에 넣음(NULL끼리는 겹쳐도 됨)
-- 새 유일 키가 member_id로 시작해 회원 외래 키의 인덱스를 겸하므로 FK_review_member_id 인덱스는 삭제
ALTER TABLE review
  MODIFY rating int NOT NULL,
  MODIFY accommodation_id bigint NOT NULL,
  MODIFY created_at datetime(6) NOT NULL,
  MODIFY member_id bigint NOT NULL,
  MODIFY content text NOT NULL,
  DROP KEY FK_review_member_id,
  ADD CONSTRAINT chk_review_rating CHECK (rating BETWEEN 1 AND 5),
  ADD CONSTRAINT chk_review_status CHECK (status COLLATE utf8mb4_0900_bin IN ('PUBLISHED', 'DELETE')),
  ADD UNIQUE KEY uk_review_member_accommodation_published
    (member_id, accommodation_id, (CASE WHEN status = 'PUBLISHED' THEN 1 END)),
  ADD CONSTRAINT FK_review_accommodation_id FOREIGN KEY (accommodation_id) REFERENCES accommodation (id),
  ADD CONSTRAINT FK_review_member_id FOREIGN KEY (member_id) REFERENCES member (id);

ALTER TABLE review_image
  MODIFY created_at datetime(6) NOT NULL,
  MODIFY review_id bigint NOT NULL,
  MODIFY image_url varchar(255) NOT NULL,
  ADD CONSTRAINT FK_review_image_review_id FOREIGN KEY (review_id) REFERENCES review (id);
