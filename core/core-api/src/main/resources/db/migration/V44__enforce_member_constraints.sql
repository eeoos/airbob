-- 회원 규칙을 스키마로 고정
-- 필수 칸(이메일, 비밀번호, 닉네임, 역할, 생성 시각) NOT NULL, 닉네임은 가입 검사와 같은 20자
-- 이메일은 대소문자, 전각·반각, ①·² 같은 원문자·위첨자처럼 글자 모양만 다른 차이를 무시하는 정렬 규칙(utf8mb4_0900_as_ci)
-- 악센트·ß가 다른 주소는 다른 회원
-- 지금 규칙(ai_ci)보다 좁게 같다고 보므로 기존 이메일끼리 새로 겹치는 일 없음
-- 칸 정렬 규칙을 바꾸므로 표를 복사해 다시 씀, 두 문장 모두 다시 실행해도 결과가 같음
ALTER TABLE member
  MODIFY email varchar(255) COLLATE utf8mb4_0900_as_ci NOT NULL,
  MODIFY password varchar(255) NOT NULL,
  MODIFY nickname varchar(20) NOT NULL,
  MODIFY role varchar(50) NOT NULL,
  MODIFY created_at datetime(6) NOT NULL;

-- 회원 이력의 역할 스냅샷 NOT NULL(상태는 V1부터 NOT NULL)
ALTER TABLE member_history
  MODIFY role varchar(50) NOT NULL;
