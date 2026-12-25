# Proposal

## Why

매일 낮 12시에 여는 선착순 할인 쿠폰 이벤트를 하려고 한다. 발급 기능은 갖췄지만, 지금은 관리자가 날마다 캠페인을 만들고 재고를 준비하는 API를 직접 불러야 한다. 하루라도 빠뜨리면 그날 이벤트가 없다.

앱이 날마다 캠페인을 만들어 열고, 관리자는 재배포 없이 조건을 바꾸거나 멈출 수 있게 한다.

## What Changes

- 앱이 5분마다 확인해, 한국 시간으로 오늘의 이벤트 캠페인이 없으면 이벤트 기본값으로 만들고 재고를 준비한다. 보통 0시 직후에 `UPCOMING`으로 목록에 나온다.
- 이벤트 기본값(할인, 수량, 발급 시각, 이름)과 켜짐 여부를 DB에 두고 관리자 API로 조회하고 수정한다. 바꾼 값은 아직 캠페인을 만들지 않은 날부터 적용하고, 그 첫 날짜를 조회와 수정의 응답에 보인다.
- 이벤트를 끄면 기본값으로 새 캠페인을 만들지 않는다. 이미 있는 캠페인은 그대로 준비하고 발급한다.
- 처음 값은 이름 "고객 감사 선착순 쿠폰", 10% 할인, 최대 2만 원, 최소 5만 원, 100장, 낮 12시~23:59:59 발급이다. 받은 쿠폰은 그날 23:59:59까지 쓴다. **처음에는 꺼져 있다.** 캠페인을 그날 0시부터 만들므로 발급 시작은 01:00 이후로만 정할 수 있다.
- 캠페인 생성 API가 선택 필드 `event_date`를 받는다. 관리자가 특정 날의 캠페인을 미리 만들면 앱은 그 캠페인을 그대로 연다. 비활성으로 만들어 두면 그날은 쉰다. 이벤트 날짜는 만든 뒤 바꿀 수 없고, 발급 시작은 그 날짜의 한국 시간 01:00 이후여야 한다.
- 한 이벤트 날짜에는 캠페인이 하나만 있다. 이미 있으면 새 오류 409/`CP019`로 거절한다.
- 관리자가 이벤트 캠페인을 날짜로 조회한다. 준비되지 않았거나 비활성인 캠페인도 나온다.
- 발급 시작 1시간 전에도 준비되지 않았으면 기존 Slack 채널로 운영자에게 한 번 알린다. 시작까지 준비하지 못한 날은 쉰다.
- 회원의 캠페인 목록에 `event_date`를 더한다. 이벤트 페이지가 여러 캠페인 가운데 이벤트를 골라내는 데 쓴다.

### 제외하는 범위

- 화면: 이벤트 페이지, 홈 배너, 쿠폰함, 관리자 화면. airbob-front에서 따로 진행한다.
- 남은 수량 표시, 주간 발급 제한, "체크인 1일 전 예약" 같은 새 사용 조건.
- 하루에 이벤트를 여러 번 여는 것.
- 회원에게 보내는 알림.
- 발급, 저장, 재건의 동작. 이벤트 캠페인도 일반 캠페인과 똑같이 발급한다.
- 부하 테스트용 캠페인. 이벤트 날짜 없는 일반 캠페인으로 지금처럼 따로 만든다.

## Capabilities

### New Capabilities

- `daily-coupon-event`: 이벤트 기본값과 켜기/끄기, 그날 캠페인의 자동 생성과 준비, 준비 실패 알림, 관리자의 이벤트 캠페인 조회

### Modified Capabilities

- `coupon-campaign-management`: 생성 API가 이벤트 날짜를 받고, 날짜마다 캠페인을 하나로 제한하며, 발급 시작이 이벤트 날짜의 한국 시간 01:00 이후가 아니면 거절하는 요구사항을 더한다
- `coupon-campaign-listing`: 목록에 이벤트 날짜를 보이는 요구사항을 더한다

## Impact

**API**

- 새로 생김: `GET /api/v1/admin/daily-coupons/policy`, `PATCH /api/v1/admin/daily-coupons/policy`, `GET /api/v1/admin/daily-coupons`
- 바뀜: `POST /api/v1/admin/coupons`(선택 필드 `event_date`), `PATCH /api/v1/admin/coupons/{couponId}`(이벤트 캠페인의 발급 시작을 이벤트 날짜의 01:00 이후가 아닌 때로 옮기면 거절), `GET /api/v1/coupons`(응답 필드 `event_date`)
- 오류 코드: `CP019`(그 날짜의 이벤트 캠페인이 이미 있음) 추가
- 기존 요청과 응답 필드는 그대로라 호환된다.

**airbob-front (`../airbob-front`, `19de544` 기준으로 확인)**

- `GET /coupons`는 `features/accommodations/detail/api/couponApiFactory.ts`에서 부른다. `mappers.ts`의 `toAccommodationCoupon`은 필요한 필드만 골라 읽으므로 `event_date`가 늘어도 지금 화면은 그대로 동작한다.
- 관리자 쿠폰 API 사용처는 없다.
- 계약 JSON `coupon-campaigns.json`이 두 저장소에 있다. 백엔드에서 `event_date`를 더하면 프런트의 사본도 맞춘다.

**데이터베이스**

- `coupon`에 NULL을 허용하는 `event_date`와 유일 키를 더하고, 한 행짜리 `daily_coupon_policy`를 만든다. 기존 행은 바꾸지 않는다.

**운영**

- 운영자 알림 종류가 하나 늘어난다. Kafka 토픽, Redis 구조, 배포 설정은 바뀌지 않는다.
- 문서: `docs/api/coupons.md`, `coupon.adoc`, `docs/operations/coupon-issuance-operations.md`, `docs/operations/coupon-time-contract.md`, `GLOSSARY.md`
