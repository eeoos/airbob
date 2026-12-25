# Spec Delta

## RENAMED Requirements

- FROM: `### Requirement: 보유한 쿠폰은 상태와 관계없이 모두 나온다`
- TO: `### Requirement: 필터를 생략하면 보유한 쿠폰이 모두 나온다`

## MODIFIED Requirements

### Requirement: 필터를 생략하면 보유한 쿠폰이 모두 나온다

`filterType`을 생략한 쿠폰함(`GET /api/v1/members/me/coupons`)에는 세션 회원의 모든 보유 쿠폰이 사용 완료와 만료까지 포함해 나온다. (MUST)

#### Scenario: 사용한 쿠폰과 만료된 쿠폰이 있다

- **GIVEN** 저장된 쿠폰으로 사용한 것, 만료된 것, 쓸 수 있는 것을 한 장씩 보유한 회원이 있다
- **WHEN** 회원이 `filterType` 없이 쿠폰함을 조회한다
- **THEN** 200이고 세 장이 각각 `USED`, `EXPIRED`, `AVAILABLE`로 나온다

#### Scenario: 받은 쿠폰이 없다

- **GIVEN** 쿠폰을 받은 적 없는 회원이 있다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200과 `infos=[]`, `current_size=0`, `has_next=false`, `next_cursor=null`을 받는다

## ADDED Requirements

### Requirement: filterType에 해당하는 상태의 쿠폰만 나온다

쿠폰함은 `filterType`이 `AVAILABLE`이면 `AVAILABLE`, `CURRENT`면 `AVAILABLE`과 `UPCOMING`, `HISTORY`면 `USED`와 `EXPIRED`인 본인 쿠폰만 내보내고, 필터에 속하지 않는 `status`는 응답에 나오지 않는다. (MUST)

#### Scenario: 네 상태의 쿠폰을 필터마다 조회한다

- **GIVEN** 저장된 쿠폰으로 `USED`, `EXPIRED`, `UPCOMING`, `AVAILABLE`인 것을 한 장씩 보유한 회원이 있고, 다른 회원도 네 상태의 쿠폰을 보유하고 있다
- **WHEN** 회원이 `filterType`을 `AVAILABLE`, `CURRENT`, `HISTORY`로 바꿔 가며 쿠폰함을 조회한다
- **THEN** 모두 200이고 나온 `status`는 차례로 `AVAILABLE` 한 장, `AVAILABLE`과 `UPCOMING` 한 장씩, `USED`와 `EXPIRED` 한 장씩이다
- **AND** 다른 회원의 쿠폰은 나오지 않는다

#### Scenario: 사용 시작 직전과 정각에 조회한다

- **GIVEN** 회원이 저장된 미사용 쿠폰 한 장을 보유하고 있다
- **WHEN** 서버 시각이 `usable_from` 1마이크로초 전일 때와 `usable_from`과 같을 때 각각 `filterType=AVAILABLE`과 `filterType=CURRENT`로 조회한다
- **THEN** 모두 200이고, 1마이크로초 전에는 `CURRENT`에만 `UPCOMING`으로 나오며 정각에는 둘 다에 `AVAILABLE`로 나온다

#### Scenario: 사용 종료 직전과 정각에 조회한다

- **GIVEN** 회원이 저장된 미사용 쿠폰 한 장을 보유하고 있다
- **WHEN** 서버 시각이 `usable_until` 1마이크로초 전일 때와 `usable_until`과 같을 때 각각 `filterType=CURRENT`와 `filterType=HISTORY`로 조회한다
- **THEN** 모두 200이고, 1마이크로초 전에는 `CURRENT`에만 `AVAILABLE`로 나오며 정각에는 `HISTORY`에만 `EXPIRED`로 나온다

#### Scenario: 사용 기간 안에 쓴 쿠폰을 조회한다

- **GIVEN** 회원이 예약에 사용한 쿠폰 한 장을 보유하고 있고 사용 기간이 남아 있다
- **WHEN** 회원이 `filterType=CURRENT`와 `filterType=HISTORY`로 각각 조회한다
- **THEN** 모두 200이고 이 쿠폰은 `HISTORY`에만 `USED`로 나온다

#### Scenario: 최소 결제 금액이 있는 쿠폰을 조회한다

- **GIVEN** 회원이 `min_payment_price`가 50000이고 사용 기간 안인 미사용 쿠폰을 보유하고 있다
- **WHEN** 회원이 `filterType=AVAILABLE`로 조회한다
- **THEN** 200이고 이 쿠폰이 `AVAILABLE`로 나온다

#### Scenario: 필터에 맞는 쿠폰이 없다

- **GIVEN** 회원이 만료된 쿠폰만 보유하고 있다
- **WHEN** 회원이 `filterType=CURRENT`로 조회한다
- **THEN** 200과 `infos=[]`, `current_size=0`, `has_next=false`, `next_cursor=null`을 받는다

### Requirement: 필터를 적용한 뒤 페이지를 나눈다

`filterType`을 보내면 `size`, `current_size`, `has_next`, `next_cursor`는 필터에 맞는 쿠폰만으로 정하며, 순서는 필터가 없을 때와 같다. (MUST)

#### Scenario: 최근에 저장된 쿠폰이 모두 만료됐다

- **GIVEN** 회원이 최근에 저장된 만료 쿠폰 20장과 그보다 먼저 저장된 쓸 수 있는 쿠폰 한 장을 보유하고 있다
- **WHEN** 회원이 `filterType=CURRENT`로 커서 없이 `size=20`을 조회한다
- **THEN** 200이고 쓸 수 있는 쿠폰 한 장이 나오며 `current_size=1`, `has_next=false`, `next_cursor=null`이다

#### Scenario: 필터에 맞지 않는 쿠폰이 사이에 섞여 있다

- **GIVEN** 회원이 쓸 수 있는 쿠폰 3장과 만료된 쿠폰 3장을 번갈아 저장된 순서로 보유하고 있다
- **WHEN** 회원이 `filterType=CURRENT`와 `size=2`로 조회한 뒤, 같은 필터와 `next_cursor`로 이어서 조회한다
- **THEN** 두 응답 모두 200이고 쓸 수 있는 쿠폰이 최근에 저장된 순서로 두 장, 한 장 나온다
- **AND** 첫 응답은 `has_next=true`, 둘째 응답은 `has_next=false`와 `next_cursor=null`이다

#### Scenario: 페이지를 넘기는 사이에 쿠폰이 만료된다

- **GIVEN** 회원이 쓸 수 있는 쿠폰 3장을 보유하고 있고 `filterType=CURRENT`와 `size=2`로 첫 페이지를 받은 뒤, 남은 한 장의 `usable_until`이 지났다
- **WHEN** 회원이 같은 필터와 `next_cursor`로 이어서 조회한다
- **THEN** 200과 `infos=[]`, `current_size=0`, `has_next=false`, `next_cursor=null`을 받는다

### Requirement: 사용과 복원이 다음 조회의 필터 결과에 반영된다

예약에 쓴 쿠폰은 다음 조회부터 `HISTORY`에 나오고, 복원된 쿠폰은 조회 시점의 사용 기간에 맞는 필터에 나온다. (MUST)

#### Scenario: 사용 기간 안에 복원된다

- **GIVEN** 회원이 쿠폰을 적용해 체크아웃했고, 그 예약이 취소돼 사용 기간 안에 쿠폰이 복원됐다
- **WHEN** 회원이 `filterType=AVAILABLE`, `CURRENT`, `HISTORY`로 각각 조회한다
- **THEN** 모두 200이고 이 쿠폰은 `AVAILABLE`과 `CURRENT`에 `AVAILABLE`로 한 장씩 나오며 `HISTORY`에는 나오지 않는다

#### Scenario: 사용 기간이 끝난 뒤 복원된다

- **GIVEN** 쿠폰을 쓴 예약이 취소돼 쿠폰이 복원됐고 `usable_until`이 지났다
- **WHEN** 회원이 `filterType=CURRENT`와 `filterType=HISTORY`로 각각 조회한다
- **THEN** 모두 200이고 이 쿠폰은 `HISTORY`에만 `EXPIRED`로 나온다

#### Scenario: 복원된 쿠폰보다 나중에 저장된 쿠폰이 있다

- **GIVEN** 쿠폰 A가 쿠폰 B보다 먼저 저장됐고, A는 예약에 썼다가 사용 기간 안에 복원됐으며, B는 쓸 수 있다
- **WHEN** 회원이 `filterType=CURRENT`로 조회한다
- **THEN** 200이고 B가 A보다 먼저 나온다

### Requirement: filterType은 정해진 값만 받는다

`filterType`은 대소문자를 구분해 `AVAILABLE`, `CURRENT`, `HISTORY`만 받고 앞뒤 공백은 무시하며, 빈 값은 생략과 같고 그 밖의 값은 400/`C004`로 거절한다. (MUST)

#### Scenario: 빈 값을 보낸다

- **GIVEN** 회원이 쓸 수 있는 쿠폰과 만료된 쿠폰을 한 장씩 보유하고 있다
- **WHEN** 회원이 `filterType=`으로 조회한다
- **THEN** 200이고 두 장이 모두 나온다

#### Scenario: 값의 앞뒤에 공백이 있다

- **GIVEN** 회원이 쓸 수 있는 쿠폰과 만료된 쿠폰을 한 장씩 보유하고 있다
- **WHEN** 회원이 앞뒤에 공백을 붙인 `HISTORY`로 조회한다
- **THEN** 200이고 만료된 쿠폰만 나온다

#### Scenario: 정해지지 않은 값을 보낸다

- **GIVEN** 회원이 로그인했다
- **WHEN** 회원이 `filterType`에 `current`, `USED`, `ALL`을 각각 보내 조회한다
- **THEN** 모두 400/`C004`를 받고 `error.data`에 `filterType`이 담긴다

#### Scenario: 이름을 snake_case로 보낸다

- **GIVEN** 회원이 쓸 수 있는 쿠폰과 만료된 쿠폰을 한 장씩 보유하고 있다
- **WHEN** 회원이 `filter_type=CURRENT`로 조회한다
- **THEN** 200이고 두 장이 모두 나온다

#### Scenario: 로그인하지 않고 정해지지 않은 값을 보낸다

- **GIVEN** 세션이 없다
- **WHEN** `filterType=ALL`로 쿠폰함을 조회한다
- **THEN** 401/`M004`를 받는다

### Requirement: 다른 필터에서 받은 커서를 거절하지 않는다

쿠폰함의 커서는 필터를 담지 않으며, 다른 필터에서 받은 커서를 보내면 그 위치보다 먼저 저장된 쿠폰을 이번 요청의 필터로 조회한다. (MUST)

#### Scenario: 보유 쿠폰에서 받은 커서로 내역을 조회한다

- **GIVEN** 회원이 저장된 순서로 만료 쿠폰 A, 쓸 수 있는 쿠폰 B, 만료 쿠폰 C, 쓸 수 있는 쿠폰 D를 보유하고 있고, `filterType=CURRENT`와 `size=1`로 조회해 D와 `next_cursor`를 받았다
- **WHEN** 회원이 그 커서와 `filterType=HISTORY`로 조회한다
- **THEN** 200이고 C와 A가 차례로 나온다
