# coupon-campaign-listing Specification

## Purpose

로그인한 회원이 지금 받을 수 있거나 곧 받을 수 있는 쿠폰 캠페인을 찾아보는 목록이다. 어떤 캠페인이 나오는지, 발급 상태를 어떻게 보이는지, 어떤 순서로 나누어 읽는지를 다룬다.

## Requirements

### Requirement: 공개된 캠페인만 목록에 나온다

캠페인 목록(`GET /api/v1/coupons`)에는 활성이고 재고 준비를 마쳤으며 발급 종료 시각 전인 캠페인만 나온다. (MUST)

#### Scenario: 조건을 모두 갖춘 캠페인이 나온다

- **GIVEN** 활성이고 재고 준비를 마쳤으며 발급 기간 안인 캠페인이 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200과 함께 `data.infos`에 이 캠페인이 나온다

#### Scenario: 비활성 캠페인은 나오지 않는다

- **GIVEN** 재고 준비를 마친 뒤 발급 시작 전에 비활성으로 바뀐 캠페인이 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인은 나오지 않는다

#### Scenario: 재고를 준비하지 않은 캠페인은 나오지 않는다

- **GIVEN** 활성이지만 재고를 준비하지 않은 캠페인이 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인은 나오지 않는다

#### Scenario: 발급 종료 시각 정각에 빠진다

- **GIVEN** 활성이고 재고 준비를 마친 캠페인이 있다
- **WHEN** 서버 시각이 발급 종료 시각과 같을 때 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인은 나오지 않는다

### Requirement: 시작 전, 매진, 이미 받은 캠페인도 목록에 나온다

발급 종료 전인 공개 캠페인은 발급 시작 전이거나 매진됐거나 회원이 이미 받았어도 목록에 나온다. (MUST)

#### Scenario: 세 가지 캠페인이 모두 나온다

- **GIVEN** 발급 종료 전인 공개 캠페인으로 시작 전인 것, 매진된 것, 회원의 발급이 저장된 것이 하나씩 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200과 함께 `data.infos`에 세 캠페인이 모두 나온다

### Requirement: 발급 시작 전이면 언제나 UPCOMING이다

`issuance_status`는 현재 시각이 발급 시작 전이면 `UPCOMING`, 시작 뒤 총수량만큼의 발급이 저장돼 있으면 `SOLD_OUT`, 그 밖에는 `OPEN`이다. (MUST)

#### Scenario: 발급 시작 직전에 조회한다

- **GIVEN** 공개된 캠페인이 있다
- **WHEN** 서버 시각이 발급 시작 1마이크로초 전일 때 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `issuance_status`는 `UPCOMING`이다

#### Scenario: 발급 시작 시각 정각에 조회한다

- **GIVEN** 총수량이 남은 공개 캠페인이 있다
- **WHEN** 서버 시각이 발급 시작 시각과 같을 때 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `issuance_status`는 `OPEN`이다

### Requirement: 매진 표시는 총수량이 모두 저장된 뒤 바뀐다

목록은 총수량만큼의 발급이 모두 쿠폰함에 저장된 뒤에만 `SOLD_OUT`으로 보이고, 확정됐지만 저장되지 않은 발급이 있으면 `OPEN`으로 보인다. (MUST)

#### Scenario: 마지막 발급이 저장되기 전에 조회한다

- **GIVEN** 총수량만큼 발급이 확정됐고 마지막 발급이 저장되기 전이다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `issuance_status`는 `OPEN`이다

#### Scenario: 총수량이 모두 저장된 뒤 조회한다

- **GIVEN** 총수량만큼의 발급이 모두 저장된 뒤이고 발급 종료 전이다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `issuance_status`는 `SOLD_OUT`이다

#### Scenario: 마지막으로 확정된 발급이 먼저 저장된다

- **GIVEN** 총수량 2인 캠페인의 발급 두 건이 확정됐고, 나중에 확정된 것만 저장된 뒤다
- **WHEN** 회원이 목록을 조회하고, 남은 발급이 저장된 뒤 다시 조회한다
- **THEN** 200이고 `issuance_status`는 처음에 `OPEN`, 다음에 `SOLD_OUT`이다

### Requirement: 돌아온 재고가 있으면 매진으로 보이지 않는다

총수량보다 적게 저장돼 있으면 마지막 번호의 발급이 이미 저장됐더라도 목록은 `SOLD_OUT`이 아니라 `OPEN`으로 보인다. (MUST)

#### Scenario: 한 건만 격리된 채 매진됐다

- **GIVEN** 총수량 100인 캠페인에서 99건은 저장된 뒤이고 1건은 격리돼 있으며 발급 기간 안이다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `issuance_status`는 `OPEN`이다

#### Scenario: 가운데 번호의 발급을 취소한 뒤 조회한다

- **GIVEN** 총수량 100인 캠페인에서 마지막 번호를 포함한 99건은 저장된 뒤이고, 격리됐던 가운데 번호의 발급은 취소됐으며 발급 기간 안이다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `issuance_status`는 `OPEN`이다

### Requirement: 발급 저장소가 멈춰도 목록을 조회할 수 있다

목록 조회는 발급 저장소가 멈춰 있어도 200으로 답한다. (MUST)

#### Scenario: 발급 저장소가 멈춘 동안 조회한다

- **GIVEN** 발급 기간 안이고 총수량이 남은 공개 캠페인이 있으며 발급 저장소가 멈춰 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인이 `issuance_status=OPEN`으로 나온다

### Requirement: 발급 시작이 늦은 캠페인부터 나온다

목록은 발급 시작 시각의 내림차순이고, 시각이 같으면 캠페인 ID의 내림차순이다. (MUST)

#### Scenario: 시작 시각이 다른 캠페인을 조회한다

- **GIVEN** 발급 시작이 어제, 내일, 다음 주인 공개 캠페인이 하나씩 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 다음 주, 내일, 어제에 시작하는 캠페인 순으로 나온다

#### Scenario: 시작 시각이 같은 캠페인을 조회한다

- **GIVEN** 발급 시작 시각이 같고 ID가 101과 102인 공개 캠페인이 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 102가 101보다 먼저 나온다

### Requirement: 커서로 다음 캠페인을 이어 읽는다

다음 페이지가 있으면 `has_next=true`와 `next_cursor`를 주고, 그 커서로 요청하면 요청 시점의 데이터에서 앞 페이지의 마지막 위치 다음부터 나온다. (MUST)

#### Scenario: 시작 시각이 같은 캠페인이 페이지 경계에 걸린다

- **GIVEN** 발급 시작 시각이 모두 같은 공개 캠페인 3개가 있다
- **WHEN** 회원이 `size=2`로 조회한 뒤 `next_cursor`로 이어서 조회한다
- **THEN** 두 응답 모두 200이고, 합치면 3개가 빠짐과 겹침 없이 한 번씩 나온다
- **AND** 두 번째 응답은 `has_next=false`, `next_cursor=null`이다

#### Scenario: 나올 캠페인이 없다

- **GIVEN** 공개된 캠페인이 없다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200과 `infos=[]`, `current_size=0`, `has_next=false`, `next_cursor=null`을 받는다

#### Scenario: 앞 페이지의 마지막 캠페인이 그사이 종료된다

- **GIVEN** 회원이 첫 페이지를 받은 뒤 그 페이지의 마지막 캠페인이 발급 종료로 목록에서 빠졌다
- **WHEN** 회원이 첫 페이지의 `next_cursor`로 조회한다
- **THEN** 200이고 빠진 캠페인의 위치 다음 캠페인부터 나온다

### Requirement: 목록의 크기와 커서를 검사한다

`size`는 생략하면 20이고 1~50을 받으며, 벗어나면 400/`C001`로, 풀 수 없거나 다른 목록에서 받은 커서는 400/`C010`으로 거절한다. (MUST)

#### Scenario: size를 생략한다

- **GIVEN** 공개 캠페인이 21개 있다
- **WHEN** 회원이 `size` 없이 목록을 조회한다
- **THEN** 200이고 20개가 나오며 `current_size=20`, `has_next=true`다

#### Scenario: size가 최댓값이다

- **GIVEN** 공개 캠페인이 51개 있다
- **WHEN** 회원이 `size=50`으로 조회한다
- **THEN** 200이고 50개가 나오며 `has_next=true`다

#### Scenario: size가 최댓값을 하나 넘는다

- **GIVEN** 회원이 로그인했다
- **WHEN** `size=51`로 조회한다
- **THEN** 400/`C001`을 받고 `error.data`에 `size`가 담긴다

#### Scenario: size가 0이다

- **GIVEN** 회원이 로그인했다
- **WHEN** `size=0`으로 조회한다
- **THEN** 400/`C001`을 받고 `error.data`에 `size`가 담긴다

#### Scenario: 쿠폰함의 커서를 보낸다

- **GIVEN** 회원이 쿠폰함 조회에서 `next_cursor`를 받았다
- **WHEN** 그 커서로 캠페인 목록을 조회한다
- **THEN** 400/`C010`을 받고 `error.data`에 `cursor`가 담긴다

### Requirement: total_quantity는 남은 수량이 아니라 총수량이다

목록의 `total_quantity`는 발급이 진행돼도 줄지 않는 캠페인의 총수량이다. (MUST)

#### Scenario: 일부가 발급된 뒤 조회한다

- **GIVEN** 총수량 100인 캠페인에서 30건이 저장된 뒤다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 이 캠페인의 `total_quantity`는 100이다

### Requirement: 목록의 시각은 UTC로 응답한다

목록의 `issue_start_at`, `issue_end_at`, `usable_from`, `usable_until`은 `Z`가 붙은 UTC 시각이다. (MUST)

#### Scenario: 한국 시간 자정에 시작하는 캠페인을 조회한다

- **GIVEN** 관리자가 `issue_start_at`을 `2027-01-01T00:00:00+09:00`으로 만든 공개 캠페인이 있다
- **WHEN** 회원이 목록을 조회한다
- **THEN** 200이고 `issue_start_at`은 `2026-12-31T15:00:00Z`다

### Requirement: 목록은 로그인한 회원에게 같은 기준으로 보인다

목록은 로그인해야 조회할 수 있고, ADMIN에게도 일반 회원과 같은 대상만 보인다. (MUST)

#### Scenario: 로그인하지 않고 잘못된 size로 조회한다

- **GIVEN** 세션이 없다
- **WHEN** `size=0`으로 목록을 조회한다
- **THEN** 400이 아니라 401/`M004`를 받는다

#### Scenario: ADMIN이 미준비 캠페인을 찾는다

- **GIVEN** 활성 ADMIN으로 로그인했고, 재고를 준비하지 않은 캠페인이 있다
- **WHEN** 목록을 조회한다
- **THEN** 200이고 이 캠페인은 나오지 않는다
