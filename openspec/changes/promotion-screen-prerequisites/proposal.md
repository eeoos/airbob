# Proposal

## Why

다음 작업은 airbob-front의 이벤트 화면과 관리자 화면이다. 화면을 만들기 전에 백엔드에서 빠진 것이 세 가지다.

- 이벤트 화면은 발급 시작까지 남은 시간을 세고 그 시각에 버튼을 연다. 회원의 기기 시계는 틀릴 수 있는데, 응답에는 보정할 서버 시각이 없다.
- 관리자 회차 조회에는 총수량만 있어 "100장 중 70장 발급"을 보여 줄 수 없다.
- 잘못 만든 이벤트를 치울 방법이 없어 관리자 목록에 계속 남는다.

## What Changes

- `GET /api/v1/promotions/{promotionId}`의 응답에 `server_time`을 더한다. 회차의 상태를 정할 때 쓴 바로 그 시각이다.
- `GET /api/v1/admin/promotions/{promotionId}/coupons`의 회차마다 `saved_count`를 더한다. MySQL에 저장된 발급 수이고, 저장된 발급이 없으면 0이다.
- `DELETE /api/v1/admin/promotions/{promotionId}`를 새로 둔다. 꺼져 있고 회차가 하나도 없는 이벤트만 실제로 지우고, 올려 둔 이미지 파일도 지운다.

| 삭제를 거절하는 경우 | 응답 | 관리자가 할 일 |
|---|---|---|
| 이벤트가 켜져 있음 | 409/`CP023` | 이벤트를 끈다 |
| 꺼져 있지만 회차가 있음 | 409/`CP024` | 회차를 먼저 지운다 |

쿠폰이 나간 이벤트에는 지울 수 없는 회차가 남으므로 이벤트도 지울 수 없다. 이런 이벤트는 지금처럼 끄거나 종료일로 끝낸다.

### 앞선 결정과 달라지는 점

`coupon-promotion`은 이벤트 삭제를 보류했다. 이번에 잘못 만든 이벤트를 치우는 용도로 한정해 넣는다(2026-12-27 사용자 결정).

### 제외하는 범위

- 저장되기 전의 발급까지 센 실시간 발급 수. `saved_count`는 급증 중에 실제보다 잠깐 적을 수 있다.
- 회원 화면의 남은 수량 표시. `saved_count`는 관리자 조회에만 있다.
- 이벤트 목록의 `server_time`. 남은 시간은 이벤트 화면에서만 센다.
- 버튼을 여는 시점과 시계 보정 방법. airbob-front가 정한다.
- 이벤트 조회의 캐시. 넣을지 아직 정하지 않았다.
- 회차까지 한꺼번에 지우는 삭제, 지운 이벤트의 복구, 소프트 딜리트.
- 관리자 목록에서 끝난 이벤트를 거르는 기능. 응답에 `start_date`, `end_date`, `is_active`가 이미 있어 화면에서 거를 수 있다.

## Capabilities

### New Capabilities

없음.

### Modified Capabilities

- `promotion-viewing`: 상세가 회차의 상태를 정한 서버 시각을 알려 주는 요구사항을 더한다
- `promotion-daily-coupons`: 관리자 회차 조회가 저장된 발급 수를 알려 주고, 발급 저장소가 멈춰도 답하는 요구사항을 더한다
- `promotion-management`: 이벤트를 지우는 조건과 거절, 이미지 파일의 삭제, 겹친 요청의 처리를 더하고, ADMIN 권한 요구사항의 대상에 삭제를 넣는다

## Impact

**API**

- 바뀜: `GET /api/v1/promotions/{promotionId}`(`server_time` 추가), `GET /api/v1/admin/promotions/{promotionId}/coupons`(`infos[].saved_count` 추가). 필드가 늘기만 한다.
- 새로 생김: `DELETE /api/v1/admin/promotions/{promotionId}`, 오류 코드 `CP023`과 `CP024`

**airbob-front (`../airbob-front`, `5c0f2b0` 기준으로 확인)**

- 세 API를 쓰는 곳이 아직 없어 깨지는 화면은 없다. 이벤트 화면과 관리자 화면이 처음부터 새 계약으로 만들어진다.
- 상세의 계약 JSON `promotion-details.json`에 `server_time`이 더해진다. 프런트에는 아직 사본이 없다.

**코드와 문서**

- `core.domain.coupon.promotion`의 이벤트 서비스와 조회, `CouponReader`, `CouponRepository`, `PromotionAdminController`, 응답 DTO, `ErrorType`
- 문서: `docs/api/coupons.md`, `coupon.adoc`, `docs/operations/coupon-time-contract.md`, `docs/operations/coupon-issuance-operations.md`, `docs/architecture/code-structure.md`, `.claude/rules/coupon.md`

**데이터베이스와 운영**

- 스키마, Redis, Kafka, 배포 설정은 바뀌지 않는다. 발급 경로도 바뀌지 않는다.
