# Proposal

## Why

지금은 발급 응답이 MySQL 커밋을 기다린다. 커밋 처리량을 넘는 급증이 오면 응답이 느려지고, 예약·결제와 함께 쓰는 커넥션 풀도 찬다. 2026-10 AWS 측정에서 초당 500건 지속 부하는 통과했지만 초당 1,000건 5초 급증에서 p95가 2.1초였고 요청 1,398건을 보내지 못했다(`docs/performance/coupon.md`).

목적은 두 가지다. 급증 때도 발급을 빠르게 확정해 응답하고, Redis·Kafka 구조를 직접 설계하고 측정해 본다(학습). 실사용자의 요구로 생긴 변경이 아니다. 구조를 고른 이유와 검토한 대안은 `docs/adr/0001-coupon-issuance-redis-kafka.md`, `docs/adr/0002-coupon-issue-number.md`에 있다.

쿠폰에는 확인된 명세 기준선이 없다. 이번 변경에서 발급뿐 아니라 목록, 쿠폰함, 캠페인 관리의 계약도 함께 확정한다.

## What Changes

- 쿠폰 전용 Redis가 재고, 중복, 발급 기간을 한 번에 판정해 발급을 확정한다. Kafka와 MySQL은 확정된 결과를 저장만 한다.
- 발급 API는 저장을 기다리지 않고 201로 답한다. 응답 직후에는 쿠폰함에 아직 없을 수 있다.
- 결과를 2초 안에 알 수 없으면 새 오류 503/`CP015`로 답한다. 확정된 발급은 시간 초과나 업무상 이유로 취소하지 않고 끝까지 저장한다.
- 발급 저장소가 멈추거나 저장이 30초 넘게 밀리면 새 발급을 503/`CP012`로 멈추고 운영자에게 알린다. 밀린 저장이 풀리면 저절로 다시 연다.
- 발급 결과 확인 API `GET /api/v1/coupons/{couponId}/issue`를 더한다(`SAVED`, `SAVING`, `NOT_ISSUED`).
- 저장할 수 없는 발급은 격리하고 다시 발행하지 않는다. 관리자 API로 격리 목록을 보고 다시 저장하거나 취소한다. 취소는 격리된 발급에만 할 수 있다.
- 발급 기록을 잃으면 모든 발급을 멈추고, 관리자가 재건 API로 되살린다.
- 초과 발급은 발급 번호(1번부터 총수량까지)와 `UNIQUE(coupon_id, issue_number)`로 막는다. `coupon_issue_unit`은 없앤다.
- **BREAKING** 캠페인 목록의 `SOLD_OUT`은 총수량이 모두 저장된 뒤에 나온다. 매진 직후 잠시 `OPEN`으로 보일 수 있다.
- **BREAKING** 발급이 시작된 캠페인의 할인 조건과 사용 기간은 회원에게 유리한 변경만 받는다. 불리한 변경이 하나라도 있으면 409/`CP014`다.
- **BREAKING** `max_discount_amount=0`은 할인 종류와 관계없이 400/`C001`이다.
- **BREAKING** 쿠폰함의 `UNAVAILABLE` 상태를 없앤다. 시작된 캠페인을 비활성으로 바꿀 수 없어 생기지 않는다.
- 발급이 시작된 캠페인도 발급 종료를 앞당길 수 있다. 지금은 409/`CP014`로 거절한다.
- 기존과 같은 값을 보내는 수정은 변경으로 보지 않고 200으로 답한다.
- 쓰지 않게 되는 503/`CP011`을 지운다.
- 화면은 발급 뒤 확인 API로 저장을 확인하고, 내 쿠폰 목록을 다시 읽어 적용하던 동작을 없앤다.

### 제외하는 범위

- 쿠폰 외의 Kafka 흐름(결제 작업, 검색 색인, 상세 캐시, 운영자 알림)과 outbox. 나중에 따로 다시 설계한다.
- 예약·결제의 쿠폰 사용, 미리보기, 복원, 재사용. 체크아웃의 잠금 순서도 바꾸지 않는다.
- 관리자의 캠페인 조회 API, 총수량 상한, 최대 할인액을 없애는 방법.
- 캠페인 목록의 "이미 받음" 표시와 화면의 다음 페이지 읽기.
- 503 응답의 `Retry-After` 헤더.
- AWS 측정과 운영체제 정지 시험. 로컬에서 측정하고 한계를 결과에 적는다.
- 총수량이 NULL인 옛 캠페인의 호환. 재고 미준비로 바꿔 발급과 목록에서 뺀다.

## Capabilities

### New Capabilities

- `coupon-issuance`: 발급 확정, 응답, 저장, 중단과 재개, 발급 결과 확인, 화면의 확인 흐름
- `coupon-campaign-listing`: 회원에게 보이는 캠페인 목록과 발급 상태 표시
- `member-coupons`: 쿠폰함의 대상, 순서, 사용 상태
- `coupon-campaign-management`: 관리자의 생성, 수정, 수량 변경, 삭제, 재고 준비
- `coupon-issuance-recovery`: 재건, 격리 목록, 다시 저장, 발급 취소

### Modified Capabilities

없음. `openspec/specs`에 쿠폰 기준선이 아직 없다.

## Impact

**API**

- 바뀜: `POST /api/v1/coupons/{couponId}/issue`, `GET /api/v1/coupons`, `GET /api/v1/members/me/coupons`, `POST /api/v1/admin/coupons`, `PATCH /api/v1/admin/coupons/{couponId}`, `PATCH .../quantity`, `DELETE /api/v1/admin/coupons/{couponId}`, `POST .../stock/prepare`
- 새로 생김: `GET /api/v1/coupons/{couponId}/issue`, 관리자 API `POST /api/v1/admin/coupon-issuance/rebuild`(재건), `GET /api/v1/admin/coupon-issuance/quarantines`(격리 목록), `POST .../quarantines/{quarantineId}/retry`(다시 저장), `POST .../quarantines/{quarantineId}/cancel`(발급 취소)
- 오류 코드: `CP015`(결과 확인 중), `CP016`(재건 거절), `CP017`(격리된 발급 없음), `CP018`(격리 상태 아님) 추가, `CP011` 삭제, `CP012`의 문구 변경

**airbob-front (`../airbob-front`, `f77c28e` 기준으로 확인)**

- 쓰는 API는 `GET /coupons`, `GET /members/me/coupons`, `POST /coupons/{id}/issue` 셋이다(`features/accommodations/detail/api/couponApiFactory.ts:16-34`). 관리자 쿠폰 API 사용처는 없다.
- `screens/accommodation-detail/useAccommodationCouponCommand.ts:98-131`은 발급 성공이나 `CP003` 뒤에 내 쿠폰 목록을 다시 읽어 적용한다. 새 구조에서는 아직 저장되지 않아 목록에 없을 수 있으므로 확인 API로 바꿔야 한다.
- `accommodationDetailErrors.ts:23-52`에는 `CP012`, `CP015` 문구가 없고, 백엔드에 없는 `CP004` 문구가 있다. `CP001` 문구는 발급이 끝난 경우까지 담도록 바꾼다.
- `model/coupon.ts:28`과 `api/__fixtures__/member-coupons.json`에 없어지는 `UNAVAILABLE`이 있다. 계약 JSON은 두 저장소가 같아야 한다.
- `mappers.ts:168,196-202`는 모르는 상태 값을 받으면 목록 전체를 오류로 만든다. 새 상태 값은 목록 API에 더하지 않는다.
- 백엔드 다음에 별도 PR로 고친다.

**데이터베이스**

- `member_coupon`에 `issue_number`, `issued_at`을 더하고 기존 행을 채운다(테이블 재작성).
- 격리 기록, 저장 수, 발급 저장소 연결 장애를 담는 테이블을 더하고 `coupon_issue_unit`을 지운다.

**인프라와 운영**

- 쿠폰 전용 Redis와 exporter, Kafka 토픽 `COUPON_ISSUANCE.events`와 `COUPON_ISSUANCE.events.DLT`를 로컬과 OCI compose에 더한다.
- Redis가 멈추면 쿠폰 발급이 바로 멈춘다. Kafka가 멈추면 발급은 확정되지만 503/`CP015`로 답하고, 저장이 30초 넘게 밀리면 새 발급이 멈춘다.
- 새 앱은 발급이 멈춘 상태로 뜬다. 재건 API를 불러야 발급이 열린다. 옛 앱과 함께 띄우지 않는다.

**문서와 규칙**

- `CLAUDE.md`, `.claude/rules/coupon.md`, `.claude/rules/messaging.md`, 쿠폰 API 가이드, 운영 런북, 시간 계약, Grafana 대시보드를 새 구조로 고친다.
