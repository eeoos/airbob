# 회원 상태·역할 운영

회원을 탈퇴(`DELETED`)나 휴면(`DORMANT`)으로 바꾸는 API는 없다. 상태는 운영자가 MySQL에서 바꾸고, 같은 트랜잭션에서 회원 이력(`member_history`)의 현재 행을 닫고 새 스냅샷을 연다. 그 뒤 아래 절차로 세션과 숙소 상세 캐시를 정리한다.
역할(MEMBER·ADMIN)은 `PATCH /api/v1/admin/members/{memberId}/role`로 바꾼다. 이 API가 이력에 요청자와 사유를 남기고, 관리자가 자기 역할을 내리는 것을 막는다. 활성 관리자가 한 명도 없을 때만 [DB로 관리자를 지정](#활성-관리자가-없을-때-관리자-지정)한다.

## 상태를 바꾼 뒤 앱이 하는 일

- 탈퇴·휴면 회원은 로그인할 수 없다. 없는 이메일·틀린 비밀번호와 같은 401(`M003`)이다.
- 세션이 남아 있어도 MySQL에서 회원을 다시 읽는 API는 401(`M004`)로 거절한다. 내 정보 조회, 위시리스트 생성, 리뷰 작성, 숙소 생성, 예약 견적·체크아웃, 관리자 API(`/api/v1/admin/**`)가 그렇다.
- 탈퇴 회원은 리뷰 목록의 작성자와 공개 숙소 상세의 호스트 자리에 닉네임 "탈퇴한 회원", 프로필 이미지 null로 보인다. 휴면 회원은 돌아올 수 있어 원래대로 보인다.
- 예약 상세·목록의 상대방(호스트에게는 게스트, 게스트에게는 호스트)은 탈퇴·휴면이어도 원래 닉네임과 이미지로 보인다. 이미 확정한 예약의 날짜는 그대로 점유한다.
- 검색 문서에는 호스트 닉네임이 없어 검색 갱신은 필요 없다.
- 호스트였다면 그 숙소는 게시 상태 그대로 검색과 상세에 보이고 새 예약도 받는다. 활성이 아닌 호스트의 숙소에 새 예약을 거절하는 것(명세 MA7-07)은 reservation·payment 작업에서 넣는다.

## 탈퇴·휴면으로 바꾸는 절차

순서를 지킨다. 세션을 먼저 지우면 그 사이 로그인한 세션이 남는다. 로그인은 회원 행을 `FOR SHARE`로 다시 읽으므로, 상태 변경이 커밋된 뒤의 로그인은 거절된다.

1. 대상이 ADMIN이면 다른 활성 관리자가 역할 API로 먼저 MEMBER로 내린다. 활성이 아닌 회원은 API로 역할을 바꿀 수 없어, 그대로 두면 휴면에서 돌아올 때 관리자로 돌아온다. API는 자기 역할을 내리는 것을 막으므로, 이 단계가 성공하면 활성 관리자가 따로 남아 있다. 대상이 유일한 활성 관리자면, 대상이 먼저 다른 활성 회원을 역할 API로 관리자로 지정하고 그 새 관리자가 대상을 내린다.

2. MySQL에서 한 트랜잭션으로 회원 상태를 바꾸고 이력을 닫고 연다. `<memberId>`와 `<사유>`를 채우고, 휴면이면 `'DELETED'`를 `'DORMANT'`로, 변경 종류 `'DELETE'`를 `'STATUS_CHANGE'`로 바꾼다. 앱처럼 회원 행을 먼저 잠근 뒤 시각을 정한다. 그래야 그사이 역할 API가 연 이력을 그보다 이른 시각으로 닫지 않는다. 시각은 앱과 같은 UTC다. 운영자는 회원이 아니므로 수정자(`updated_by`)는 비우고, 누가 했는지는 운영 기록에 따로 남긴다.

   ```sql
   START TRANSACTION;
   SET @member_id = <memberId>;
   SELECT role, status FROM member WHERE id = @member_id FOR UPDATE;
   -- ADMIN·ACTIVE면(1 뒤에 다시 승격됨) ROLLBACK 하고 1부터 다시
   -- 행이 없거나 그 밖에 MEMBER·ACTIVE가 아니면(다른 운영자가 먼저 바꿈 등) ROLLBACK 하고 멈춤

   SET @now = UTC_TIMESTAMP(6);
   UPDATE member SET status = 'DELETED', updated_at = @now, updated_by = NULL
   WHERE id = @member_id AND status = 'ACTIVE' AND role = 'MEMBER';
   -- 바뀐 행이 1이 아니면 ROLLBACK 하고 멈춤

   UPDATE member_history SET valid_to = @now
   WHERE member_id = @member_id AND valid_to = '9999-12-31 23:59:59';

   INSERT INTO member_history (member_id, email, nickname, role, status, thumbnail_image_url, created_at, created_by,
     history_created_at, change_type, change_reason, source_system, valid_from)
   SELECT id, email, nickname, role, status, thumbnail_image_url, created_at, created_by,
     @now, 'DELETE', '<사유>', 'OPS', @now
   FROM member WHERE id = @member_id;

   COMMIT;
   ```

3. 일반 Redis(`redis` 컨테이너)에서 그 회원의 세션 세대 키를 지운다. 그 회원의 세션은 모두 무효가 되고 다른 회원의 세션은 그대로다.

   ```
   DEL AUTH_SESSION_GENERATION:<memberId>
   ```

4. 탈퇴로 바꿨으면, 상세 캐시 전용 Redis(`redis-cache` 컨테이너)에서 그 회원이 호스트인 숙소의 상세 캐시를 지운다. 휴면은 표시가 바뀌지 않으므로 건너뛴다.

   ```sql
   SELECT id FROM accommodation WHERE member_id = <memberId>;
   ```

   숙소마다 값과 쓰기 허가를 한 명령으로 함께 지운다. 허가가 남으면 상태 변경 전에 시작한 조회가 옛 호스트 표시를 다시 저장할 수 있다.

   ```
   DEL airbob:cache:accommodation-detail:v1:{<accommodationId>} airbob:cache:accommodation-detail:load-permit:{<accommodationId>}
   ```

휴면을 활성으로 되돌릴 때는 2만 한다. `status = 'ACTIVE'`, 조건 `status = 'DORMANT'`, 변경 종류 `'STATUS_CHANGE'`로 바꾼다. 확인 SELECT가 MEMBER·DORMANT가 아니면 ROLLBACK 하고 멈춘다(휴면 해제에는 1이 없어 다시 할 단계가 없다). 회원은 다시 로그인한다. 1에서 내린 역할은 돌아오지 않으므로 필요하면 역할 API로 다시 지정한다.

## 활성 관리자가 없을 때 관리자 지정

처음 관리자를 정하거나 활성 관리자가 한 명도 남지 않아 역할 API를 부를 사람이 없을 때만 DB로 지정한다. 대상은 활성 회원이어야 한다. 한 번에 한 운영자만 한다. 두 사람이 동시에 하면 둘 다 활성 관리자 0명을 보고 각자 지정할 수 있다. 잠금과 시각, 수정자는 위 2와 같은 까닭으로 같은 순서를 따른다. 역할은 요청마다 MySQL에서 다시 읽으므로 세션과 캐시는 정리하지 않는다.

```sql
SELECT COUNT(*) FROM member WHERE role = 'ADMIN' AND status = 'ACTIVE';
-- 0이 아니면 역할 API를 쓰고 여기서 멈춤

START TRANSACTION;
SET @member_id = <memberId>;
SELECT role, status FROM member WHERE id = @member_id FOR UPDATE;
-- MEMBER·ACTIVE가 아니면 ROLLBACK 하고 멈춤

SET @now = UTC_TIMESTAMP(6);
UPDATE member SET role = 'ADMIN', updated_at = @now, updated_by = NULL
WHERE id = @member_id AND status = 'ACTIVE' AND role = 'MEMBER';
-- 바뀐 행이 1이 아니면 ROLLBACK 하고 멈춤

UPDATE member_history SET valid_to = @now
WHERE member_id = @member_id AND valid_to = '9999-12-31 23:59:59';

INSERT INTO member_history (member_id, email, nickname, role, status, thumbnail_image_url, created_at, created_by,
  history_created_at, change_type, change_reason, source_system, valid_from)
SELECT id, email, nickname, role, status, thumbnail_image_url, created_at, created_by,
  @now, 'ROLE_CHANGE', '<사유>', 'OPS', @now
FROM member WHERE id = @member_id;

COMMIT;
```

## 절차를 빠뜨리거나 늦췄을 때

- 2의 이력 문장을 빠뜨리면 이력의 현재 행이 바뀌기 전 상태로 남아, 이력으로 본 회원 상태가 실제와 달라진다.
- 3을 빠뜨리면 회원 행을 읽지 않는 API(위시리스트 수정·조회, 쿠폰 발급, 예약 조회·결제 등)는 세션이 끝날 때까지 그대로 쓸 수 있다. 세션은 마지막 요청 뒤 1시간, 로그인 뒤 최대 12시간이다.
- 4를 빠뜨리면 공개 숙소 상세는 캐시 수명(기본 10분에 무작위로 최대 2분을 더한 시간) 동안 옛 호스트 닉네임과 이미지를 보인다.
