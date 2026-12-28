# Proposal

## Why

이벤트 상세(`GET /api/v1/promotions/{promotionId}`)는 발급 시작 앞뒤로 조회가 몰릴 수 있는 화면인데, 누가 조회해도 내용이 같은 응답을 요청마다 SELECT 네 번으로 다시 만든다. 로컬에서 앱의 CPU를 2개로 제한하고 재 보니 초당 약 1,800건에서 한계에 닿았고, 그때 함께 보낸 예약 견적의 응답 중앙값도 3ms대에서 758ms로 늘었다.

읽은 데이터를 앱 메모리에 1초 담는 시험 코드로는 같은 조건에서 초당 약 5,300건까지 답했다. 화면이 발급 시작 순간에 상세를 실제로 얼마나 다시 읽는지는 아직 모른다. 이벤트 화면을 만들기 전이다.

## What Changes

- 이벤트 상세가 읽은 이벤트, 회차, 저장된 발급 수를 앱 메모리에 1초 담아 다시 쓴다. 응답의 필드와 모양은 그대로다.
- 완성된 응답이 아니라 읽은 데이터를 담는다. `server_time`, 오늘 회차, `issuance_status`, `next_issue_start_at`은 요청마다 다시 계산하므로 발급 시작과 종료는 지금처럼 제시간에 보인다.
- **관리자가 바꾼 내용과 매진 표시가 상세에 최대 1초 늦게 보인다.** 발급의 판정, 이벤트 목록, 관리자 조회는 늦어지지 않는다.

### 기존 명세와 달라지는 점

2026-12-28에 사용자가 받아들였다.

| 지금 명세 | 바뀐 뒤 |
|---|---|
| 이벤트를 끄는 수정이 200으로 끝나면 회원 상세는 404/`CP020`이다 | 최대 1초 동안 200이 나올 수 있다. 목록에서 빠지는 것과 발급 중단은 지금처럼 바로다 |
| 이벤트 이름, 설명, 이미지는 바로 회원 화면에 보인다 | 목록에는 바로, 상세에는 최대 1초 늦게 보인다 |
| 마지막 발급이 저장된 뒤 조회하면 `SOLD_OUT`이다 | 최대 1초 동안 `OPEN`이 나올 수 있다 |
| 발급 종료를 앞당기거나 회차를 지우면 상세의 `coupon`에서 빠진다 | 최대 1초 동안 남아 있을 수 있다. 발급 요청은 지금처럼 바로 404/`CP001`이다 |

방금 켠 이벤트도 그 직전에 누군가 상세를 조회했다면 최대 1초 동안 404/`CP020`일 수 있다.

### 제외하는 범위

- 이벤트 목록(`GET /api/v1/promotions`)과 관리자 조회의 캐시.
- 쿠폰 발급의 판정과 저장. 판정은 계속 쿠폰 전용 Redis가 한다.
- 여러 서버가 함께 쓰는 Redis 캐시, 브라우저와 CDN의 캐시(`Cache-Control`).
- 관리자가 바꿨을 때 캐시를 바로 비우는 것(design 4).
- 캐시 적중률 지표.
- 기존 `CommonCodeCache`의 읽기 실패 처리(design 6).
- AWS 측정, 발급과 상세 조회가 함께 몰리는 부하의 측정.

## Capabilities

### New Capabilities

없음.

### Modified Capabilities

- `promotion-viewing`: 상세가 읽은 내용을 1초까지 다시 쓰는 것, 그동안에도 시각에 따른 값은 제시간에 바뀌는 것, 읽기 실패는 다시 쓰지 않는 것을 더하고, 매진 표시의 시나리오를 맞춘다
- `promotion-management`: 이벤트를 고치거나 껐을 때 회원 상세에 보이는 시점을 바꾼다
- `promotion-coupon-management`: 발급 종료를 앞당기거나 회차를 지웠을 때 회원 상세에 보이는 시점을 바꾼다

`promotion-daily-coupons`에도 앱이 회차를 준비한 뒤 상세에 나온다는 시나리오가 있다. 준비한 직후에 보인다고 정하지는 않아 고치지 않으며, `promotion-viewing`의 새 요구사항을 따른다.

## Impact

**API**

- 응답의 필드와 오류 코드는 그대로다. 바뀐 내용이 상세에 보이는 시점만 달라진다.

**airbob-front (`../airbob-front`, 2026-12-28에 `origin/main` `5c0f2b0`과 로컬에 받아 둔 모든 브랜치에서 확인)**

- 이 API를 부르는 코드가 없어 깨지는 화면은 없다. 이벤트 화면을 아직 올리지 않은 다른 작업 폴더에서 만들고 있는지는 확인하지 못했다.
- 이벤트 화면은 새로고침했을 때 `SOLD_OUT` 다음에 잠깐 `OPEN`이 나올 수 있다는 전제로 만든다(design 4).

**코드와 문서**

- `core.domain.coupon.promotion`: `PromotionQueryService`와 새 캐시 컴포넌트. 라이브러리는 이미 쓰는 Caffeine 그대로다.
- 테스트: `CouponApiScenarioSupport`와 이것을 쓰는 상세 조회 테스트
- 문서: `docs/api/coupons.md`, `coupon.adoc`, `docs/operations/coupon-time-contract.md`, `docs/operations/coupon-issuance-operations.md`, `docs/architecture/code-structure.md`, `.claude/rules/coupon.md`
- 측정: `load-test/`에 상세 조회 부하를 더하고 `docs/performance/history/`에 결과를 남긴다

**데이터베이스와 운영**

- 스키마, Redis, Kafka, 배포 설정은 바뀌지 않는다.
