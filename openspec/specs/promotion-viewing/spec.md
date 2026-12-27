# promotion-viewing Specification

## Purpose

회원과 비회원이 진행 중인 쿠폰 이벤트를 목록과 상세로 보고, 오늘 받을 수 있는 회차와 다음에 열리는 시각을 아는 기능이다. 홈 배너도 이 목록을 읽는다. 쿠폰을 받는 규칙은 다루지 않는다.

## Requirements

### Requirement: 목록에는 켜져 있고 끝나지 않은 이벤트가 나온다

이벤트 목록(`GET /api/v1/promotions`)은 켜져 있고 종료일이 오늘(한국 날짜)보다 이르지 않은 이벤트를 나누지 않고 모두 200과 `data.infos`로 돌려준다. 시작일 전인 이벤트와 오늘 회차가 매진되거나 없는 이벤트도 나온다. (MUST)

#### Scenario: 여러 상태의 이벤트가 있다

- **GIVEN** 시작일이 내일인 켜진 이벤트, 오늘 회차가 매진된 켜진 이벤트, 꺼진 이벤트, 종료일이 어제인 켜진 이벤트가 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 앞의 두 이벤트만 `id`, `name`, `description`, `image_url`, `start_date`, `end_date`와 함께 나온다

#### Scenario: 마지막 날이 지난다

- **GIVEN** 종료일이 12월 31일인 켜진 이벤트가 있다
- **WHEN** 회원이 `2026-12-31T14:59:59Z`와 `2026-12-31T15:00:00Z`에 목록을 조회한다
- **THEN** 처음에는 이 이벤트가 나오고 다음에는 나오지 않는다

#### Scenario: 상시 이벤트가 있다

- **GIVEN** 종료일을 정하지 않고 만든 켜진 이벤트가 있다
- **WHEN** 회원이 목록과 상세를 조회한다
- **THEN** 둘 다 200이고 `end_date`는 `9999-12-31`이다

#### Scenario: 보일 이벤트가 없다

- **GIVEN** 켜져 있는 이벤트가 없다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 `infos`는 빈 목록이다

### Requirement: 목록은 노출 순서대로 나온다

목록은 `display_order`의 오름차순이고, 값이 같으면 나중에 만든 이벤트가 먼저 나온다. (MUST)

#### Scenario: 순서가 같은 이벤트가 있다

- **GIVEN** `display_order`가 차례로 2, 1, 1인 이벤트 A, B, C를 이 순서로 만들어 켰다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 C, B, A 순으로 나온다

### Requirement: 상세는 이벤트와 오늘 회차를 함께 돌려준다

이벤트 상세(`GET /api/v1/promotions/{promotionId}`)는 켜진 이벤트의 이름, 설명, 이미지, 시작일, 종료일과 함께 오늘 회차를 `coupon`으로 돌려준다. `coupon`은 오늘 회차가 활성이고 재고 준비를 마쳤으며 발급 종료 전일 때만 있고 그 밖에는 null이다. 발급 요청에 쓸 `id`, 이름, 할인 조건, 발급·사용 기간(`Z`가 붙은 UTC), `total_quantity`, `event_date`, `issuance_status`를 담는다. (MUST)

#### Scenario: 발급 중인 회차가 있다

- **GIVEN** 켜진 이벤트의 총수량 100인 오늘 회차에서 30건이 저장됐고 발급 기간 안이다
- **WHEN** 회원이 상세를 조회하고 `coupon.id`로 발급을 요청한다
- **THEN** 상세는 200이고 `coupon.issuance_status=OPEN`, `coupon.total_quantity=100`이며 발급은 201을 받는다

#### Scenario: 오늘 회차가 준비되지 않았거나 쉬는 날이다

- **GIVEN** 오늘 회차를 아직 준비하지 못한 켜진 이벤트와 오늘 회차가 비활성인 켜진 이벤트가 있다
- **WHEN** 회원이 두 상세를 조회한다
- **THEN** 둘 다 200이고 `coupon`은 null이다

#### Scenario: 오늘 회차의 발급 종료 시각이 됐다

- **GIVEN** 발급 종료가 18:00:00인 켜진 이벤트의 오늘 회차가 있다
- **WHEN** 한국 시간으로 18시 정각에 회원이 상세를 조회한다
- **THEN** 200이고 `coupon`은 null이다

### Requirement: 없거나 꺼진 이벤트의 상세는 구별할 수 없다

상세는 없는 이벤트와 꺼진 이벤트에 똑같이 404/`CP020`으로, 숫자가 아닌 ID에 400/`C004`로 답한다. ADMIN에게도 같다. 종료일이 지난 켜진 이벤트는 200이고 `coupon`과 `next_issue_start_at`이 모두 null이다. (MUST)

#### Scenario: 꺼진 이벤트를 조회한다

- **GIVEN** 활성 ADMIN으로 로그인했고 꺼진 이벤트가 있다
- **WHEN** 회원용 상세를 꺼진 이벤트와 없는 ID로 각각 조회한다
- **THEN** 둘 다 본문의 오류가 같은 404/`CP020`을 받는다

#### Scenario: 끝난 이벤트의 주소로 들어온다

- **GIVEN** 종료일이 어제인 켜진 이벤트가 있다
- **WHEN** 회원이 상세를 조회한다
- **THEN** 200이고 이벤트 이름이 나오며 `coupon`과 `next_issue_start_at`은 null이다

### Requirement: 상세는 다음에 열리는 시각을 알려 준다

`next_issue_start_at`은 `coupon`에 담은 회차 다음에 열릴 회차의 발급 시작(UTC)이고, `coupon`이 null이면 지금부터 가장 먼저 열릴 회차의 것이다. 이미 만든 회차는 그 회차의 시각을, 아직 없는 날은 이벤트의 발급 시작을 쓰고, 비활성 회차의 날과 발급 시작이 지난 날과 기간 밖의 날은 건너뛴다. 열릴 회차가 없으면 null이다. (MUST)

#### Scenario: 하루 동안 시각에 따라 달라진다

- **GIVEN** 발급 시작이 12:00:00인 켜진 상시 이벤트가 있고 오늘은 12월 28일이다
- **WHEN** 회원이 오늘 회차가 준비되기 전, 준비된 뒤 발급 시작 전, 발급 중, 매진 뒤에 각각 상세를 조회한다
- **THEN** `coupon`은 차례로 null, `UPCOMING`, `OPEN`, `SOLD_OUT`이다
- **AND** `next_issue_start_at`은 처음에 `2026-12-28T03:00:00Z`, 나머지는 모두 `2026-12-29T03:00:00Z`다

#### Scenario: 시작일 전이다

- **GIVEN** 시작일이 1월 1일이고 발급 시작이 12:00:00인 켜진 이벤트가 있으며 오늘은 12월 28일이다
- **WHEN** 회원이 상세를 조회한다
- **THEN** 200이고 `coupon`은 null, `next_issue_start_at`은 `2027-01-01T03:00:00Z`다

#### Scenario: 내일은 쉬고 모레는 시작 시각이 다르다

- **GIVEN** 12월 28일 회차가 발급 중인 켜진 이벤트에 29일의 비활성 회차와 30일 15:00:00에 시작하는 회차를 미리 만들었다
- **WHEN** 회원이 28일에 상세를 조회한다
- **THEN** 200이고 `next_issue_start_at`은 `2026-12-30T06:00:00Z`다

#### Scenario: 마지막 날이다

- **GIVEN** 종료일이 오늘인 켜진 이벤트의 오늘 회차가 매진됐다
- **WHEN** 회원이 상세를 조회한다
- **THEN** 200이고 `coupon.issuance_status`는 `SOLD_OUT`, `next_issue_start_at`은 null이다

#### Scenario: 오늘 회차를 제시간에 열지 못했다

- **GIVEN** 켜진 상시 이벤트의 오늘 회차를 준비하지 못한 채 발급 시작이 지났다
- **WHEN** 회원이 상세를 조회한다
- **THEN** 200이고 `coupon`은 null, `next_issue_start_at`은 내일의 발급 시작이다

### Requirement: 회차의 상태는 저장된 발급으로 정한다

`issuance_status`는 현재 시각이 발급 시작 전이면 `UPCOMING`, 시작 뒤 총수량만큼의 발급이 모두 저장돼 있으면 `SOLD_OUT`, 그 밖에는 `OPEN`이다. 확정됐지만 저장되지 않았거나 격리된 발급은 세지 않는다. (MUST)

#### Scenario: 발급 시작 시각의 경계에 조회한다

- **GIVEN** 재고가 남은 오늘 회차가 있다
- **WHEN** 서버 시각이 발급 시작 1마이크로초 전일 때와 정각일 때 회원이 상세를 조회한다
- **THEN** `issuance_status`는 차례로 `UPCOMING`과 `OPEN`이다

#### Scenario: 마지막 발급이 저장되기 전과 저장된 뒤에 조회한다

- **GIVEN** 총수량만큼 발급이 확정됐고 한 건이 저장되기 전이다
- **WHEN** 회원이 상세를 조회하고, 그 발급이 저장된 뒤 다시 조회한다
- **THEN** `issuance_status`는 차례로 `OPEN`과 `SOLD_OUT`이다

#### Scenario: 한 건이 격리된 채 매진됐다

- **GIVEN** 총수량 100인 회차에서 마지막 번호를 포함한 99건은 저장됐고 1건은 격리돼 있으며 발급 기간 안이다
- **WHEN** 회원이 상세를 조회한다
- **THEN** `issuance_status`는 `OPEN`이다

### Requirement: 이벤트 조회는 로그인 여부와 관계없이 같다

목록과 상세는 로그인하지 않아도 조회할 수 있고 비로그인 요청, 회원, ADMIN에게 같은 내용으로 답한다. 세션 쿠키가 무효하거나 세션 저장소 장애로 세션을 확인할 수 없으면 쿠키 없이 보낸 요청과 같게 답한다. (MUST)

#### Scenario: 로그인하지 않고 조회한다

- **GIVEN** 세션이 없고 켜진 이벤트의 오늘 회차가 발급 기간 안이다
- **WHEN** 목록과 상세를 조회한다
- **THEN** 둘 다 200이고 같은 시각에 회원이 조회한 본문과 같다

#### Scenario: 세션을 확인할 수 없다

- **GIVEN** 켜진 이벤트가 있다
- **WHEN** 만료된 세션의 쿠키로, 그리고 세션 저장소가 멈춘 동안 로그인한 회원의 쿠키로 목록과 상세를 조회한다
- **THEN** 401이 아니라 모두 200을 받는다

### Requirement: 발급 저장소가 멈춰도 이벤트를 조회할 수 있다

목록과 상세는 발급 저장소가 멈춰 있어도 200으로 답한다. (MUST)

#### Scenario: 발급 저장소가 멈춘 동안 조회한다

- **GIVEN** 켜진 이벤트의 오늘 회차가 발급 기간 안이고 재고가 남았으며 발급 저장소가 멈춰 있다
- **WHEN** 회원이 상세를 조회한다
- **THEN** 200이고 `coupon.issuance_status`는 `OPEN`이다

### Requirement: 상세는 회차의 상태를 정한 서버 시각을 알려 준다

상세의 200 응답은 `coupon`, `issuance_status`, `next_issue_start_at`을 정할 때 쓴 서버 시각을 `server_time`(`Z`가 붙은 UTC)으로 돌려준다. `coupon`이나 `next_issue_start_at`이 null이어도 `server_time`은 있다. (MUST)

#### Scenario: 발급 시작 직전과 정각에 조회한다

- **GIVEN** 재고가 남은 오늘 회차의 발급 시작이 `2026-12-28T03:00:00Z`다
- **WHEN** 서버 시각이 발급 시작 1마이크로초 전일 때와 정각일 때 회원이 상세를 조회한다
- **THEN** 둘 다 200이고 `server_time`은 차례로 `2026-12-28T02:59:59.999999Z`와 `2026-12-28T03:00:00Z`다
- **AND** `coupon.issuance_status`는 차례로 `UPCOMING`과 `OPEN`이다

#### Scenario: 보여 줄 회차가 없다

- **GIVEN** 오늘 회차를 아직 준비하지 못한 켜진 이벤트와 종료일이 어제인 켜진 이벤트가 있다
- **WHEN** 회원이 두 상세를 조회한다
- **THEN** 둘 다 200이고 `coupon`은 null이며 `server_time`은 조회한 시각이다
