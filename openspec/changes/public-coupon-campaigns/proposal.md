# Proposal

## Why

airbob-front는 로그인하지 않은 방문자에게도 오늘의 선착순 이벤트를 보여 주는 공개 페이지를 만든다. 그런데 이벤트를 찾을 수 있는 `GET /api/v1/coupons`는 로그인해야 부를 수 있어, 방문자는 가입하기 전에 오늘의 혜택과 시작 시각을 볼 수 없다.

## What Changes

- `GET /api/v1/coupons`를 로그인 없이 부를 수 있다. 이미 공개된 다른 GET처럼 같은 경로의 HEAD도 함께 공개된다.
- 비로그인 요청, 일반 회원, ADMIN이 같은 목록을 받는다. 응답 필드, 정렬, 페이지, 목록에 나오는 조건은 그대로다.
- 비로그인으로 잘못된 `size`나 `cursor`를 보내면 401/`M004`가 아니라 로그인한 요청과 같은 400을 받는다.
- 세션 쿠키가 무효하거나 세션 저장소 장애로 세션을 확인할 수 없으면, 이미 공개된 다른 GET처럼 쿠키 없이 보낸 요청과 같게 처리한다.
- `docs/api`와 API 문서의 로그인 안내를 바뀐 동작에 맞춘다.

### 제외하는 범위

- 오늘의 이벤트 한 건만 돌려주는 API. 화면이 이 목록에서 `event_date`로 고른다.
- 발급 요청, 발급 결과 확인, 내 쿠폰 목록, 관리자 API. 지금처럼 로그인이 필요하다.
- 발급이 끝난 이벤트의 표시. 끝난 캠페인은 목록에서 빠지므로 이벤트가 없는 날과 구별되지 않는다. 화면 문구로 다룬다.
- 목록의 캐시와 요청 수 제한.
- 화면. airbob-front에서 따로 진행한다.

## Capabilities

### New Capabilities

없음.

### Modified Capabilities

- `coupon-campaign-listing`: "목록은 로그인한 회원에게 같은 기준으로 보인다"를 로그인 여부와 관계없이 같은 목록이 보이는 것으로 바꾸고, 세션을 확인할 수 없는 요청의 처리를 더한다

## Impact

**API**

- 바뀜: `GET /api/v1/coupons`의 인증. 로그인한 호출의 결과는 그대로라 기존 호출과 호환된다. 새 오류 코드는 없다.
- 시작 전인 캠페인의 이름, 혜택, 총수량, 시작 시각도 로그인 없이 보인다. 지금도 가입한 회원이면 누구나 보는 값이고, 회원별 정보는 응답에 없다.

**airbob-front (`../airbob-front`, `main`의 `a8e03ed` 기준으로 확인)**

- 지금의 호출은 `src/features/coupons/api/couponApiFactory.ts`의 `getCampaigns` 하나이고, 숙소 상세(`AccommodationDetailController`)가 로그인한 회원에게만 쓴다. 이 화면은 달라지지 않는다.
- 공개 이벤트 페이지는 그 저장소의 OpenSpec 변경 `add-daily-coupon-event`가 만든다. 이 목록을 쓰려면 그쪽에서 다음을 맞춰야 한다.
  - 그 제안서는 아직 "로그인 전용 `GET /api/v1/coupons`로 대신하지 않는다"고 적고 별도의 공개 조회를 기다린다. 이 목록을 쓰는 것으로 고쳐야 한다.
  - `createCouponCampaignsQueryOptions`는 로그인한 회원이 없으면 요청을 보내지 않고, `event_date`를 읽는 코드도 없다.
  - 오늘의 이벤트가 첫 페이지에 있다는 보장은 없다. 발급 시작이 더 늦은 캠페인이 앞에 나오므로, 찾지 못했고 `has_next`가 참이면 `next_cursor`로 이어서 읽는다. 이벤트의 발급 시작은 언제나 그 이벤트 날짜 안이므로, `issue_start_at`이 한국 시간으로 오늘 0시보다 이른 항목이 나오면 그 뒤에는 오늘의 이벤트가 없다.
- 계약 JSON `coupon-campaigns.json`은 응답이 바뀌지 않아 그대로다.

**코드와 문서**

- 공개 GET 경로를 정하는 `SessionAuthFilter`. 쿠폰 조회와 발급 코드는 바뀌지 않는다.
- 문서: `docs/api/coupons.md`, `docs/api/conventions.md`, `coupon.adoc`

**데이터베이스와 운영**

- 스키마, Redis, Kafka, 배포 설정은 바뀌지 않는다.
- 로그인하지 않은 방문자의 조회만큼 MySQL 읽기가 늘어난다(design.md의 Risks).
