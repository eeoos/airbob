-- V51__enforce_common_code_constraints.sql
-- 공통 코드 두 테이블의 식별자 비교와 생성 시각을 스키마로 고정
--  * 그룹 코드·코드는 글자가 정확히 같은 것만 같은 값(utf8mb4_0900_bin)
--    - 지금 규칙(utf8mb4_0900_ai_ci)은 대소문자·악센트·전각을 무시해 ÀMENITY_TYPE·ＡMENITY_TYPE 경로도 AMENITY_TYPE을 찾음
--    - utf8mb4_bin은 뒤 공백을 무시(PAD SPACE)해 'WIFI '도 WIFI를 찾으므로 뒤 공백까지 구분하는 NO PAD인 0900_bin
--    - 서버가 대문자로 바꿔 저장·조회하므로 대소문자를 구분해도 같은 값이 갈리지 않음
--    - 지금 규칙보다 좁게 같다고 보므로 기존 기본 키끼리 새로 겹치는 일 없음
--    - 목록 정렬(group_code, 같은 sort_order 안의 code)도 글자 코드 순서로 바뀜, 지금 규칙은 밑줄을 숫자·영문자 앞에, 새 규칙은 뒤에 둠
--      V6 시드는 그룹 안의 sort_order가 모두 달라 지금 목록 순서는 그대로
--  * 생성 시각 NOT NULL, 생략하면 지금처럼 DB가 채움(기본값 유지)
--  * 코드를 참조하는 테이블(숙소 유형 accommodation.type, 편의시설 accommodation_amenity.amenity_code)에는 외래 키를 두지 않음
--    - 기본 키가 (group_code, code) 복합 키라 참조하려면 테이블마다 늘 같은 값인 그룹 코드 열을 더해야 함
--    - 쓰기마다 참조 검증 비용이 듦
--    - 그래서 쓰기 전 애플리케이션 검증(CommonCodeReader의 캐시 검사와 저장 직전 공유 잠금 재검사)이 활성 그룹의 활성 코드만 받음(설계 결정, 2026-12-19 사용자 확인)
--  * 삭제·채움 없음, 규칙을 어기는 옛 행(생성 시각 NULL)이 있으면 ALTER가 실패(옛 데이터는 재적재 전에 지움)
--  * 외래 키가 걸린 열은 정렬 규칙을 바꿀 수 없어(ERROR 3780) 그룹 외래 키를 지웠다가 같은 이름으로 다시 검
--  * 뒤 두 ALTER는 테이블을 복사해 다시 씀
--  * 문장마다 따로 커밋되므로 중간 실패 뒤에는 V51 전 상태로 되돌린 뒤 flyway repair·재실행
--    - 둘째 ALTER(그룹 테이블)에서 실패: 외래 키만 없는 상태, 외래 키를 같은 이름으로 다시 검
--    - 셋째 ALTER(코드 테이블)에서 실패: 그룹 테이블만 바뀌어 두 열의 정렬 규칙이 달라 외래 키를 걸 수 없는 상태
--      그룹 테이블 group_code를 utf8mb4_0900_ai_ci로 되돌린 뒤 외래 키를 다시 검(생성 시각 NOT NULL은 재실행에도 그대로라 둠)
--  * 이전 바이너리도 대문자로 저장·조회하므로 그대로 동작

ALTER TABLE common_code
  DROP FOREIGN KEY fk_common_code_group;

ALTER TABLE common_code_group
  MODIFY group_code varchar(50) COLLATE utf8mb4_0900_bin NOT NULL,
  MODIFY created_at datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);

ALTER TABLE common_code
  MODIFY group_code varchar(50) COLLATE utf8mb4_0900_bin NOT NULL,
  MODIFY code varchar(50) COLLATE utf8mb4_0900_bin NOT NULL,
  MODIFY created_at datetime(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  ADD CONSTRAINT fk_common_code_group FOREIGN KEY (group_code) REFERENCES common_code_group (group_code);
