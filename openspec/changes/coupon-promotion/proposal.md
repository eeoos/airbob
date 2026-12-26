## Why

지금은 매일 여는 이벤트가 `daily_coupon_policy` 한 행뿐이라 이벤트를 하나만 운영할 수 있고, 날마다 쿠폰의 ID가 바뀌어 홈 배너나 이벤트 화면이 가리킬 고정 주소가 없다. 이벤트의 이름·이미지·기간·노출 순서를 둘 자리도 없고, 이벤트를 꺼도 이미 만든 쿠폰은 계속 발급된다.

쿠폰의 상위로 이벤트(`promotion`)를 두어 여러 이벤트를 함께 운영하고, 회원에게는 바뀌지 않는 이벤트 주소를, 관리자에게는 화면과 발급을 함께 멈추는 스위치를 준다.

## What Changes

- 구조를 `promotion`(이벤트) → `coupon`(회차) → `member_coupon`(회원이 받은 쿠폰)으로 바꾼다. 회차는 이벤트의 한국 날짜 하루에 하나이고 재고도 하나다. 회원은 회차마다 한 장 받는다.
- **BREAKING** 모든 쿠폰은 이벤트에 속하고 이벤트 날짜를 가진다. 이벤트 없는 쿠폰은 만들 수 없다.
- 관리자는 이벤트만 만들고, 회차는 하루짜리 이벤트도 앱이 날마다 만들어 준비한다. 이벤트는 시작일과 종료일을 가지며, 상시 이벤트의 종료일은 `9999-12-31`이다.
- 이벤트는 이름, 쿠폰 이름, 설명, 이미지, 노출 순서(`display_order`), 할인 조건, 발급 시각, 총수량, 사용 일수를 가진다. 사용 일수는 받은 날을 포함해 세며, 1이면 그날만, 7이면 6일 뒤 23:59:59(KST)까지 쓴다.
- 새 이벤트는 꺼진 채로 만들어지고 이미지가 없으면 켤 수 없다.
- **BREAKING** 이벤트를 끄면 목록·상세와 발급이 바로 함께 멈추고, 다시 켜면 남은 수량과 시간만큼 이어서 발급한다. 이미 받은 쿠폰은 그대로 쓸 수 있다. 지금은 꺼도 이미 있는 쿠폰이 열린다.
- 특정 날짜의 회차만 미리 다르게 만들 수 있다(쉬는 날, 특별한 날). 날짜와 바꿀 값만 보내고 나머지는 이벤트 값을 쓴다.
- 회차의 발급은 이벤트 날짜 안에서 끝나야 한다. 지금은 관리자가 발급 종료를 다음 날로 늦출 수 있다.
- 재고를 준비한 적 없는 회차는 발급 시작 시각이 지났어도 고치거나 지울 수 있어, 장애로 제시간에 못 연 회차를 관리자가 늦게라도 열 수 있다. 앱이 스스로 늦게 열지는 않는다.
- 회원용 이벤트 목록(`GET /api/v1/promotions`)과 상세(`GET /api/v1/promotions/{promotionId}`)를 로그인 없이 볼 수 있게 추가한다. 상세는 오늘 회차와 다음에 열리는 시각을 서버가 계산해 준다.
- **BREAKING** 쿠폰 캠페인 목록 `GET /api/v1/coupons`를 없앤다.
- **BREAKING** 관리자 API를 이벤트 기준으로 바꾼다. `/api/v1/admin/daily-coupons/policy`(GET·PATCH), `GET /api/v1/admin/daily-coupons`, `POST /api/v1/admin/coupons`를 없애고 이벤트 만들기·조회·수정·이미지 업로드, 회차 조회·미리 만들기 API를 둔다. `/api/v1/admin/coupons/{couponId}`의 수정·수량 변경·삭제·재고 준비는 유지한다.
- 쿠폰 이름 앞에 날짜를 붙이지 않는다.
- 준비하지 못한 회차의 운영자 알림은 이벤트마다 날짜별로 한 번 남긴다.
- 용어집에 "이벤트"와 "회차"를 정한다.

### 뒤집는 결정

| 이전 결정 | 이번 결정 | 이유 |
|---|---|---|
| 별도 이벤트 테이블은 날짜 하나를 위해 조인과 생성 단계가 늘어 버림(2026-12-25 `daily-coupon-event`) | `promotion` 테이블을 둠 | 상위 테이블이 이제 날짜뿐 아니라 노출, 순서, 이미지, 고정 주소, 여러 이벤트의 기본값을 맡음 |
| 여러 이벤트를 함께 운영하지 않음(같은 변경의 Non-Goal) | 함께 운영함 | 홈 배너와 이벤트 목록이 여러 이벤트를 보여 줌 |
| 꺼도 이미 있는 쿠폰은 열림 | 화면과 발급이 함께 멈춤 | 할인 값을 잘못 넣은 이벤트를 바로 멈출 방법이 필요함 |
| 기본값으로 만든 쿠폰은 그날에만 씀 | 사용 일수로 정함 | 받은 날부터 며칠 쓰는 이벤트도 운영함 |
| 준비하지 못한 날은 늦게 열지 않음 | 관리자가 늦게 열 수 있음 | 앱이 스스로 늦게 여는 것만 막으면 충분함 |
| 쿠폰 이름 앞에 날짜를 붙임 | 붙이지 않음 | 날짜는 `event_date`로 알 수 있고, 이름 길이 제한이 247자로 줄던 문제도 없어짐 |
| 쿠폰 목록을 로그인 없이 공개(#356) | 쿠폰 목록을 없앰 | 공개 조회는 이벤트 목록과 상세가 이어받음 |

### 제외하는 범위

- 이미 받은 쿠폰의 회수. 나중에 정할 것: 회수 단위, 이미 예약에 쓴 쿠폰과 그 예약을 취소할 때의 처리, 쿠폰함의 표시와 안내. 정액 할인에는 최대 할인액이 적용되지 않아, 할인 값을 잘못 넣은 채 나간 쿠폰의 피해가 큰 점도 그때 함께 본다.
- 이벤트 삭제. 하지 않기로 한 것이 아니라 보류한 것이다. 그동안은 끄거나 종료일로 끝낸다.
- 여러 날이 재고 하나를 나눠 쓰는 이벤트, 이벤트 전체에서 회원당 한 장으로 막는 제한
- 배너 전용 이미지. 한 장을 함께 써 보고 잘리는 모양이 문제가 되면 추가한다.
- 이벤트 목록·상세의 캐시. 이 변경이 끝난 뒤 따로 논의한다.
- 발급·복구 명세와 코드 클래스 이름에 남은 "캠페인" 정리
- 관리자 화면과 회원 화면(airbob-front)의 구현

## Capabilities

### New Capabilities

- `promotion-management`: 관리자가 이벤트를 만들고 조회·수정하고, 이미지를 올리고, 켜고 끄는 기능. 끄고 켤 때 화면과 발급이 어떻게 되는지를 포함한다.
- `promotion-daily-coupons`: 이벤트의 회차를 날마다 만들어 준비하고, 특정 날짜만 미리 다르게 정하고, 회차를 조회하고, 준비하지 못한 회차를 알리는 기능
- `promotion-coupon-management`: 관리자가 회차 하나의 설정과 총수량을 바꾸고, 재고를 준비하고, 지우는 기능. `coupon-campaign-management`를 이어받으며, 재고를 준비한 적 없는 회차는 시작 시각이 지나도 고치고 지울 수 있게 한다.
- `promotion-viewing`: 회원과 비회원이 이벤트 목록과 상세를 보는 기능. 오늘 회차의 상태와 다음에 열리는 시각을 포함한다.

### Modified Capabilities

- `daily-coupon-event`: 명세를 없애고 `promotion-management`와 `promotion-daily-coupons`가 이어받는다.
- `coupon-campaign-listing`: 명세를 없애고 `promotion-viewing`이 이어받는다.
- `coupon-campaign-management`: 명세를 없애고 `promotion-coupon-management`가 이어받는다. 쿠폰을 직접 만드는 요구사항은 `promotion-daily-coupons`의 회차 미리 만들기로 바뀐다.
- `coupon-issuance`: 꺼진 이벤트의 회차에 온 발급 요청과 결과 확인의 응답을 정한다.
- `coupon-issuance-recovery`: 꺼진 이벤트의 회차가 재건으로 열리지 않게 한다.
- `member-coupons`: 이벤트를 꺼도 보유 쿠폰이 그대로인 것을 정하고, 없어지는 쿠폰 목록의 커서를 쓰는 시나리오를 고친다.

## Impact

- **API**: 위 BREAKING 항목. 발급(`POST /api/v1/coupons/{couponId}/issue`)과 결과 확인(`GET` 같은 경로), 쿠폰함의 경로와 응답 형식은 그대로다.
- **airbob-front**(`../airbob-front`, `origin/main` 확인): `GET /api/v1/coupons`를 `src/features/coupons/api/couponApiFactory.ts`의 `getCampaigns`와 `src/features/coupons/queries/readQueryOptions.ts`가 부르고, 숙소 상세 화면(`src/screens/accommodation-detail`)과 e2e 테스트 세 개가 쓴다. 이 사용처를 정리한 프런트가 백엔드보다 먼저 배포되어야 한다. 없어지는 관리자 API의 사용처는 없다. 진행 중인 프런트 작업이 옛 계약으로 설계했는지는 확인하지 못했다.
- **데이터베이스**: `promotion` 테이블을 만들고 `coupon`에 `promotion_id`를 더하며 `event_date`를 NOT NULL로 바꾸고, 유일 키를 `(promotion_id, event_date)`로 바꾼다. `daily_coupon_policy`는 없앤다. 이벤트에 속하지 않는 옛 쿠폰은 남기지 않는다. 운영은 V38에 멈춰 있어 재적재 때 함께 반영된다.
- **발급 저장소(Redis)와 Kafka**: 키와 메시지는 `couponId`로만 동작하므로 형식이 바뀌지 않는다. 끈 이벤트의 회차를 닫아 두는 처리와, 주기 작업·재건·중단 감시가 그 상태를 따르는 처리가 더해진다.
- **운영·문서**: `docs/api/coupons.md`, `docs/operations/coupon-issuance-operations.md`, `docs/operations/coupon-time-contract.md`, `docs/architecture/airbob-erd.dbml`, `core/core-api/src/docs/asciidoc/coupon.adoc`, `GLOSSARY.md`, `.claude/rules/coupon.md`, 계약 JSON `coupon-campaigns.json`
- **부하 테스트**: `load-test/k6/coupon/run_local_e2e.py`가 없어지는 `POST /api/v1/admin/coupons`로 쿠폰을 만들므로 새 API로 바꾼다.
