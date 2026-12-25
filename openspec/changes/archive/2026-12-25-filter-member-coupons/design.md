# Design

## Context

목적과 바뀌는 계약은 proposal.md와 명세에 있다. 여기에는 구현 방식만 적는다.

설계를 제약하는 지금 상태는 다음과 같다.

- 쿠폰함은 보유 쿠폰과 캠페인을 조인한 뒤 `(created_at, id)` 내림차순으로 `size + 1`행을 읽는다. 인덱스는 `idx_member_coupon_member_created_id (member_id, created_at DESC, id DESC)`다.
- 상태는 조회가 끝난 뒤 `MemberCouponStatus.resolve()`가 정한다. 부르는 곳은 `MemberCouponPage.Item.of` 하나다. 예약에 쓸 때는 이 상태를 보지 않고 `Coupon.isUsable()`과 미사용일 때만 바꾸는 UPDATE로 검증한다.
- `used`는 `member_coupon`에, 사용 기간은 `coupon`에 있다. 사용 기간은 받은 뒤에도 바뀔 수 있어 `member_coupon`에 복사하지 않는다.
- 보유 쿠폰의 상태와 예약에서의 사용은 모두 앱의 `Clock`으로 판정한다(`docs/operations/coupon-time-contract.md`).

## Goals / Non-Goals

**Goals:**

- 응답의 `status`와 필터가 어긋날 수 없게 한다. 프런트는 탭에 속하지 않는 상태가 섞인 응답을 정상 목록으로 표시하지 않으므로, 한 건만 어긋나도 탭 전체가 오류로 보인다.
- 필터가 없는 조회의 결과와 SQL 한 번이라는 비용을 그대로 둔다.

**Non-Goals:**

- `Coupon.isUsable()`과의 통합. 이 메서드는 캠페인의 활성 여부까지 보는 예약 검증이고, 목록의 상태는 활성 여부를 보지 않는다.
- 예약 목록의 필터 구조 변경.

## Decisions

### 1. 상태는 조회 SQL의 식 하나로 정한다

`MemberCouponRepositoryImpl`에 상태를 정하는 QueryDSL `CASE` 식을 하나 두고, SELECT와 WHERE가 같은 식을 쓴다.

```text
CAST(CASE WHEN used                 THEN USED
          WHEN usable_until <= :now THEN EXPIRED
          WHEN usable_from  >  :now THEN UPCOMING
          ELSE AVAILABLE END AS MemberCouponStatus)
```

- `CASE`를 HQL의 `cast(... as MemberCouponStatus의 전체 이름)`로 감싼다. Hibernate 7.4는 enum을 내는 `CASE`를 SELECT에서는 읽지만, WHERE의 `CASE IN (상태들)`에서는 형을 정하지 못해 예외를 낸다. `CASE`를 `Expressions.enumTemplate`으로 바꾸거나 상태를 enum 리터럴로 넘겨도 같은 예외가 난다.
- `MemberCouponProjection`은 `used` 대신 `status`를 담는다. `used`를 쓰던 곳은 상태 계산뿐이다.
- `MemberCouponStatus.resolve()`와 `MemberCouponPage.Item`을 지운다. `MemberCouponPage`는 `HostReservationPage`처럼 조회 결과를 그대로 담는다. enum에는 판정이 조회에 있다는 것과 적용 순서를 주석으로 남긴다.

대안과 버린 이유는 다음과 같다.

- **Java 계산을 두고 같은 규칙을 WHERE에 다시 쓰기**(예약 목록의 방식): 기준이 두 곳에 남아 일치를 테스트로만 지킨다. `now`의 정밀도도 따로 맞춰야 한다. 앱의 시각은 마이크로초보다 세밀할 수 있고 MySQL은 `DATETIME(6)`으로 바꿀 때 반올림하므로, 경계에서 두 판정이 갈릴 수 있다.
- **조건은 메서드 하나에 두고, WHERE에는 상태 대신 1과 0을 내는 `CASE`를 따로 만들기**: 표준 형만 쓰지만 SELECT와 WHERE의 식이 둘이 된다.
- **필터 없이 읽고 Java에서 거르며 모자라면 더 읽기**: 기준은 하나지만 조회 횟수가 쌓인 쿠폰 수에 따라 늘고, 한 응답이 여러 시점의 데이터를 섞는다.

### 2. 필터는 상태의 묶음으로 정의한다

`MemberCouponFilterType`이 자기 상태들을 가진다(`AVAILABLE`, `CURRENT`, `HISTORY`). WHERE는 `CASE 식 IN (필터의 상태들)`이고, 필터가 null이면 조건을 붙이지 않는다. 필터마다 조건을 따로 쓰지 않으므로 상태 규칙이 바뀌어도 필터는 고칠 것이 없다.

`ReservationFilterType`은 상태 묶음을 갖지 않는다. 예약의 필터는 상태에 체크아웃 시각을 더한 조건이라 묶음만으로 표현할 수 없기 때문이다. 두 enum을 하나로 합치지 않는다.

### 3. 시각은 요청마다 한 번 읽어 조회에 넘긴다

`CouponQueryService.getMyCoupons`가 지금처럼 `CouponTimeProvider.now()`를 한 번 부르고, `CouponReader`를 거쳐 리포지토리에 넘긴다. SELECT와 WHERE가 한 문장에서 같은 값을 쓰므로 한 응답 안에서 기준이 갈리지 않는다. 페이지마다 시각은 새로 읽는다. 여러 페이지를 한 시점으로 묶지 않는 것은 지금과 같다.

DB 시각으로 바꾸지 않는다. 예약 검증이 앱의 시각을 쓰므로 목록만 바꾸면 `AVAILABLE`로 보인 쿠폰이 예약에서 거절되는 폭이 두 시계의 차이만큼 생긴다.

### 4. 요청 매개변수와 커서는 예약 목록과 같게 한다

컨트롤러는 `@RequestParam(required = false) MemberCouponFilterType filterType`을 받는다. 빈 값, 공백, 모르는 값, `error.data`는 Spring의 enum 변환과 기존 `ApiControllerAdvice`가 처리하므로 새 코드를 두지 않는다.

커서에 필터를 넣지 않는다. 넣으면 이미 나간 커서와 형식이 달라지고 예약 목록과도 달라진다. 다른 필터의 커서는 위치로만 쓰이며, 본인 쿠폰만 나오는 것은 `member_id` 조건이 지킨다.

### 5. 인덱스를 더하지 않는다

필터에 맞는 쿠폰이 `size`보다 적으면 그 회원의 보유 쿠폰을 끝까지 읽는다. 한 캠페인에서 한 장만 받으므로 행 수는 캠페인 수를 넘지 않는다.

2026-12-25에 별도 MySQL 8.4.11 컨테이너에서 손으로 쓴 SQL을 `EXPLAIN ANALYZE`로 한 번씩 쟀다. 캠페인은 3,650개, 보유 쿠폰은 전체 104,015행이다. 하루 한 장씩 받아 그날만 쓰는 회원이고, 지금 쓸 수 있는 쿠폰은 없다.

| 조회 | 365장 보유 | 3,650장 보유 |
|---|---|---|
| `CURRENT` | 0.49ms | 4.2ms |
| `AVAILABLE` | 재지 않음 | 4.7ms |
| `HISTORY` | 재지 않음 | 0.16ms |

- `HISTORY`는 맞는 행이 앞에 모여 있어 21행에서 멈춘다.
- `(member_id, used, created_at, id)` 인덱스는 쓴 쿠폰만 미리 거른다. 쌓이는 것은 만료 쿠폰이고 만료 여부는 `coupon`에 있어 효과가 작다.
- 데이터가 모두 메모리에 올라온 상태에서 합성 데이터로 잰 값이라 규모만 참고한다.

같은 날 구현한 SQL(`cast` 포함)을 같은 조건(보유 쿠폰 전체 104,025행)에서 필터마다 9번씩 다시 쟀다. 네 조회 모두 `idx_member_coupon_member_created_id`를 쓰고 정렬을 따로 하지 않는다. 값은 중앙값이다.

| 조회 | 365장 보유 | 3,650장 보유 |
|---|---|---|
| 생략 | 0.26ms | 0.21ms |
| `AVAILABLE` | 0.60ms | 5.70ms |
| `CURRENT` | 0.54ms | 6.12ms |
| `HISTORY` | 0.09ms | 0.30ms |

## Risks / Trade-offs

- [Hibernate 문서는 `cast`의 대상으로 `String`, `Integer` 같은 기본 형만 적고, enum의 전체 이름은 문법이 받지만 보장하지 않음] → 받아들인다(2026-12-25 사용자 결정). 버전을 올릴 때 지원이 끊기면 실제 MySQL로 필터를 조회하는 `MemberCouponReadIntegrationTest`가 실패한다.
- [상태 규칙을 DB 없이 단위 테스트할 수 없음] → 경계 9가지를 실제 MySQL로 확인하는 `MemberCouponReadIntegrationTest`가 이미 있고, 여기에 필터별 결과를 더한다.
- [판정이 마이크로초로 반올림된 시각을 쓰게 되어, 사용 시작과 종료의 1마이크로초 안쪽에서 예약 검증과 다를 수 있음] → 받아들인다. 예약에 쓸 수 있는지는 예약 견적과 체크아웃이 다시 확인한다.
- [숙소 상세가 `AVAILABLE`을 쓰면 이미 쓴 쿠폰이 발급할 수 있는 것처럼 보임] → `docs/api/coupons.md`에 캠페인 목록과 합쳐 발급 여부를 정하는 화면은 필터를 쓰지 않는다고 적는다.
- [필터를 모르는 이전 서버는 `filterType`을 조용히 무시하고 모든 상태를 줌] → 아래 배포 순서를 지킨다.

## Migration Plan

- 스키마 변경이 없어 마이그레이션과 쓰기 차단이 없다. 되돌리면 `filterType`이 무시되고 기존 조회는 그대로 동작한다.
- 운영 배포는 멈춰 있고 프런트는 계속 배포된다. 쿠폰함 화면은 이 변경이 운영에 배포된 뒤에 내보내야 한다.
