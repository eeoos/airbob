# Proposal

## Why

쿠폰함 화면은 지금 쓸 수 있는 쿠폰과 지난 내역을 탭으로 나눠 보여 주려고 한다. 지금의 `GET /api/v1/members/me/coupons`는 모든 상태를 최근에 저장된 순서로만 준다. 매일 여는 이벤트의 쿠폰은 그날 만료되므로, 최근 20장이 모두 만료 쿠폰이면 그 뒤에 있는 쓸 수 있는 쿠폰이 첫 페이지에 나오지 않는다.

서버가 상태로 먼저 거른 뒤 페이지를 나누게 한다.

## What Changes

- `GET /api/v1/members/me/coupons`가 선택 쿼리 `filterType`을 받는다.

| 값 | 나오는 상태 | 쓰는 곳 |
|---|---|---|
| `AVAILABLE` | `AVAILABLE` | 예약에 쓸 쿠폰을 고르는 화면(아래 Impact 참고) |
| `CURRENT` | `AVAILABLE`, `UPCOMING` | 쿠폰함의 보유 쿠폰 탭 |
| `HISTORY` | `USED`, `EXPIRED` | 쿠폰함의 사용 완료·만료 탭 |
| 생략 | 모든 상태 | 지금의 호출 |

- 필터는 페이지를 나누기 전에 적용한다. 정렬, 커서 형식, 응답 구조는 그대로다.
- 이름과 값의 처리는 예약 목록의 `filterType`과 같다. 빈 값은 생략과 같고, 모르는 값은 400/`C004`다.
- 상태를 정하는 규칙은 바뀌지 않는다. 다만 판정하는 곳을 애플리케이션에서 조회 SQL로 옮겨, 응답의 상태와 필터가 같은 식을 쓰게 한다.

### 제외하는 범위

- 최소 결제 금액처럼 예약 금액에 따른 적용 가능 여부. `AVAILABLE`은 사용 여부와 사용 기간만 본다. 금액 조건은 지금처럼 예약 견적이 확인한다.
- 상태별 개수, 다른 정렬 순서, 상태를 하나씩 고르는 필터.
- 필터와 커서의 짝을 검사하는 것. 예약 목록처럼 필터를 바꾸면 커서 없이 처음부터 읽는다.
- 새 인덱스와 마이그레이션.
- 화면. airbob-front에서 따로 진행한다.

## Capabilities

### New Capabilities

없음.

### Modified Capabilities

- `member-coupons`: "보유한 쿠폰은 상태와 관계없이 모두 나온다"를 필터를 생략한 조회로 한정하고, 필터별로 나오는 상태, 필터 뒤의 페이지 나누기, 사용과 복원의 반영, `filterType` 값의 검사, 필터를 바꿨을 때의 커서에 대한 요구사항을 더한다

## Impact

**API**

- 바뀜: `GET /api/v1/members/me/coupons`(선택 쿼리 `filterType`). 생략하면 지금과 같아 기존 호출은 그대로 호환된다. 새 오류 코드는 없다.

**airbob-front (`../airbob-front`, `9a47118` 기준으로 확인)**

- 지금의 호출은 `src/features/coupons/api/couponApiFactory.ts`의 `getMyCoupons` 하나이고 쿼리를 보내지 않는다. 숙소 상세(`AccommodationDetailController`)와 예약 확인(`ReservationReviewController`)이 함께 쓴다. 두 화면은 이 변경만으로는 달라지지 않는다.
- 쿠폰함은 그 저장소의 OpenSpec 변경 `add-member-coupon-wallet`의 둘째 PR에서 `CURRENT`와 `HISTORY`를 쓴다. 그 PR은 이 계약이 먼저 확정되기를 기다린다.
- **숙소 상세는 `AVAILABLE`로 바꾸면 안 된다.** 이 화면은 캠페인 목록에서 보유 쿠폰을 뺀 나머지를 발급할 수 있는 쿠폰으로 보여 준다(`couponRules.ts`의 `mergeCoupons`). `AVAILABLE`만 받으면 이미 썼거나 아직 사용 시작 전인 쿠폰이 다시 발급할 수 있는 것처럼 보인다. 발급 기능이 이벤트 페이지로 옮겨질 때까지 필터 없이 조회한다.
- `AVAILABLE`을 지금 쓰는 화면은 없다. 예약 화면이 첫 20장 제한을 없앨 때 쓴다.
- 계약 JSON `member-coupons.json`은 응답이 바뀌지 않아 그대로다.

**코드와 문서**

- `core.domain.coupon`의 보유 쿠폰 조회와 `CouponController`. 발급, 예약의 쿠폰 사용과 복원은 바뀌지 않는다.
- 문서: `docs/api/coupons.md`, `coupon.adoc`, `docs/architecture/code-structure.md`

**데이터베이스와 운영**

- 스키마, Redis, Kafka, 배포 설정은 바뀌지 않는다.
