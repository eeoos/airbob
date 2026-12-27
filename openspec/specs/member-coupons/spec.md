# member-coupons Specification

## Purpose

회원이 보유한 쿠폰과 지금 쓸 수 있는지를 확인하는 목록이다. 발급이 저장된 쿠폰만 보이며, 사용·만료 같은 상태와 최근에 저장된 순서를 다룬다. 예약에서 쿠폰을 쓰고 복원하는 규칙은 다루지 않는다.

## Requirements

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

### Requirement: 저장된 쿠폰만 쿠폰함에 나온다

확정된 발급은 저장된 뒤에 쿠폰함에 나오며, 저장되기 전이거나 격리된 동안에는 나오지 않는다. (MUST)

#### Scenario: 저장되기 전에 조회한다

- **GIVEN** 회원이 201을 받았고 발급이 저장되기 전이다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰은 나오지 않는다

#### Scenario: 저장된 뒤 조회한다

- **GIVEN** 회원이 201을 받았고 발급이 저장된 뒤다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰이 한 장 나온다

#### Scenario: 격리된 동안 조회한다

- **GIVEN** 회원의 발급이 격리돼 있고 다른 쿠폰 한 장은 저장된 뒤다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 저장된 쿠폰 한 장만 나온다

### Requirement: 최근에 저장된 쿠폰부터 나온다

쿠폰함은 발급을 확정한 시각이 아니라 저장된 시각의 내림차순이며, 저장 시각이 같아도 순서가 한 가지로 정해진다. (MUST)

#### Scenario: 먼저 확정된 쿠폰이 나중에 저장된다

- **GIVEN** 쿠폰 A가 쿠폰 B보다 먼저 확정됐지만 B가 먼저 저장되고 A가 나중에 저장됐다
- **WHEN** 두 쿠폰이 모두 저장된 뒤 회원이 쿠폰함을 조회한다
- **THEN** 200이고 A가 B보다 먼저 나온다

#### Scenario: 저장 시각이 같은 쿠폰이 페이지 경계에 걸린다

- **GIVEN** 저장 시각이 모두 같은 쿠폰 3장을 캠페인 101, 102, 103의 차례로 저장한 회원이 있다
- **WHEN** 회원이 `size=2`로 조회한 뒤 `next_cursor`로 이어서 조회한다
- **THEN** 두 응답 모두 200이고 `coupon_id`는 차례로 103, 102와 101이다
- **AND** 두 번째 응답은 `current_size=1`, `has_next=false`, `next_cursor=null`이다

#### Scenario: 페이지를 넘기는 사이에 새 쿠폰이 저장된다

- **GIVEN** 쿠폰 3장을 보유한 회원이 `size=2`로 첫 페이지를 받은 뒤 새 쿠폰 한 장이 저장됐다
- **WHEN** 회원이 첫 페이지의 `next_cursor`로 조회하고, 커서 없이 다시 조회한다
- **THEN** 커서로 조회하면 남은 한 장만 나오고, 커서 없이 조회하면 새 쿠폰이 맨 앞에 나온다

### Requirement: 쿠폰 상태는 사용 여부와 사용 기간으로 정한다

보유 쿠폰은 사용했으면 `USED`, 사용 종료 시각 이후면 `EXPIRED`, 사용 시작 전이면 `UPCOMING`, 사용 기간 안이면 `AVAILABLE`이며 앞의 조건이 우선한다. (MUST)

#### Scenario: 사용 시작 직전에 조회한다

- **GIVEN** 회원이 저장된 미사용 쿠폰을 보유하고 있다
- **WHEN** 서버 시각이 `usable_from` 1마이크로초 전일 때 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `UPCOMING`이다

#### Scenario: 사용 시작 시각 정각에 조회한다

- **GIVEN** 회원이 저장된 미사용 쿠폰을 보유하고 있다
- **WHEN** 서버 시각이 `usable_from`과 같을 때 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `AVAILABLE`이다

#### Scenario: 사용 종료 시각 정각에 조회한다

- **GIVEN** 회원이 저장된 미사용 쿠폰을 보유하고 있다
- **WHEN** 서버 시각이 `usable_until`과 같을 때 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `EXPIRED`다

#### Scenario: 사용한 쿠폰의 사용 기간이 끝난다

- **GIVEN** 예약에 사용한 쿠폰이 있고 `usable_until`이 지났다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `EXPIRED`가 아니라 `USED`다

### Requirement: 예약에 쓰거나 복원한 결과가 쿠폰함에 보인다

체크아웃에 적용한 쿠폰은 결제 완료 전부터 `USED`로 보이고, 복원되면 조회 시점의 사용 기간으로 상태를 다시 정한다. (MUST)

#### Scenario: 결제 완료 전에 조회한다

- **GIVEN** 회원이 쿠폰을 적용해 체크아웃했고 결제는 완료되지 않았다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `USED`다

#### Scenario: 사용 기간 안에 복원된다

- **GIVEN** 쿠폰을 쓴 예약이 취소돼 쿠폰이 복원됐고 사용 기간 안이다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰이 `AVAILABLE`로 한 장 나온다

#### Scenario: 사용 기간이 끝난 뒤 복원된다

- **GIVEN** 쿠폰을 쓴 예약이 취소돼 쿠폰이 복원됐고 `usable_until`이 지났다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `EXPIRED`다

### Requirement: 발급 종료와 매진은 보유 쿠폰의 상태를 바꾸지 않는다

캠페인의 발급 기간이 끝나거나 매진된 사실만으로는 이미 보유한 쿠폰의 상태가 바뀌지 않는다. (MUST)

#### Scenario: 매진되고 발급 기간이 끝난 캠페인의 쿠폰을 조회한다

- **GIVEN** 회원이 저장된 미사용 쿠폰을 보유하고 있고, 캠페인은 매진된 뒤 발급 기간이 끝났으며, 사용 기간 안이다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `status`는 `AVAILABLE`이다

### Requirement: 쿠폰함은 캠페인의 현재 설정을 보여 준다

쿠폰함의 이름, 설명, 할인 조건, 사용 기간과 그에 따른 상태는 받은 시점이 아니라 조회 시점의 캠페인 설정을 따른다. (MUST)

#### Scenario: 받은 뒤 사용 종료가 늦춰진다

- **GIVEN** 회원이 저장된 미사용 쿠폰을 보유하고 있고, 그 뒤 관리자가 `usable_until`을 한 달 늦췄다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `usable_until`은 늦춰진 시각이다

#### Scenario: 확정과 저장 사이에 설정이 바뀐다

- **GIVEN** 회원이 201을 받았고 발급이 저장되기 전에, 관리자가 캠페인 이름을 고치고 `usable_until`을 한 달 늦췄다
- **WHEN** 저장된 뒤 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 이름과 `usable_until`은 바뀐 값이다

### Requirement: 쿠폰함의 coupon_id는 캠페인 ID다

쿠폰함의 `coupon_id`는 발급 요청에 쓴 캠페인 ID와 같다. (MUST)

#### Scenario: 발급에 쓴 ID와 견준다

- **GIVEN** 회원이 캠페인 101에서 201을 받았고 발급이 저장된 뒤다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `coupon_id`는 101이다

### Requirement: 쿠폰함은 본인 것만 보인다

쿠폰함은 로그인해야 조회할 수 있고, 요청에 무엇을 넣어도 세션 회원의 쿠폰만 나온다. (MUST)

#### Scenario: 로그인하지 않고 조회한다

- **GIVEN** 세션이 없다
- **WHEN** 쿠폰함을 조회한다
- **THEN** 401/`M004`를 받는다

#### Scenario: 쿼리에 다른 회원의 ID를 넣는다

- **GIVEN** 회원 A와 B가 서로 다른 쿠폰을 한 장씩 보유하고 있다
- **WHEN** 회원 A가 쿼리에 회원 B의 ID를 넣어 쿠폰함을 조회한다
- **THEN** 200이고 회원 A의 쿠폰만 나온다

#### Scenario: 다른 회원이 받은 커서를 보낸다

- **GIVEN** 회원 B가 자기 쿠폰함 조회에서 `next_cursor`를 받았고, 회원 A는 그 위치보다 먼저 저장된 쿠폰 한 장을 보유하고 있다
- **WHEN** 회원 A가 그 커서로 쿠폰함을 조회한다
- **THEN** 200이고 회원 A의 그 쿠폰만 나온다

### Requirement: 발급 저장소가 멈춰도 쿠폰함을 조회할 수 있다

쿠폰함 조회는 발급 저장소가 멈춰 있어도 저장된 쿠폰을 200으로 답한다. (MUST)

#### Scenario: 발급 저장소가 멈춘 동안 조회한다

- **GIVEN** 회원이 저장된 쿠폰을 보유하고 있고 발급 저장소가 멈춰 있다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 저장된 쿠폰이 나온다

### Requirement: 회원 상태가 바뀌어도 보유 쿠폰은 그대로다

회원이 휴면이나 탈퇴로 바뀌어도 보유 쿠폰의 소유자와 사용 기록은 바뀌지 않는다. (MUST)

#### Scenario: 휴면으로 바뀐 뒤 남은 세션으로 조회한다

- **GIVEN** `USED`와 `AVAILABLE` 쿠폰을 한 장씩 보유한 회원이 로그인한 뒤 휴면으로 바뀌었다
- **WHEN** 휴면 전에 만든 세션으로 쿠폰함을 조회한다
- **THEN** 200이고 두 쿠폰이 이전과 같은 상태로 나온다

### Requirement: 쿠폰함의 시각은 UTC로 응답한다

쿠폰함의 `usable_from`, `usable_until`은 `Z`가 붙은 UTC 시각이다. (MUST)

#### Scenario: 한국 시간 자정에 끝나는 쿠폰을 조회한다

- **GIVEN** 관리자가 `usable_until`을 `2027-03-01T00:00:00+09:00`으로 만든 캠페인의 쿠폰이 저장된 뒤다
- **WHEN** 회원이 쿠폰함을 조회한다
- **THEN** 200이고 이 쿠폰의 `usable_until`은 `2027-02-28T15:00:00Z`다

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

- **GIVEN** 회원이 저장된 순서로 만료 쿠폰 A, 쓸 수 있는 쿠폰 B와 C, 만료 쿠폰 D를 보유하고 있고, `filterType=CURRENT`와 `size=1`로 조회해 C와 `next_cursor`를 받았다
- **WHEN** 회원이 그 커서와 `filterType=HISTORY`로 조회한다
- **THEN** 200이고 A만 나온다

### Requirement: 이벤트를 꺼도 보유 쿠폰은 그대로 쓴다

이벤트를 끄거나 이벤트가 끝나도 이미 보유한 쿠폰의 상태와 사용 조건은 바뀌지 않는다. (MUST)

#### Scenario: 꺼진 이벤트의 쿠폰을 쓴다

- **GIVEN** 회원이 저장된 미사용 쿠폰을 보유하고 있고 사용 기간 안이며, 관리자가 그 이벤트를 껐다
- **WHEN** 회원이 쿠폰함을 조회하고 최소 결제 금액을 채운 견적에 이 쿠폰을 적용한다
- **THEN** 쿠폰함의 `status`는 `AVAILABLE`이고 할인된 견적이 만들어진다

### Requirement: 쿠폰함의 size와 cursor를 검사한다

쿠폰함의 `size`는 생략하면 20이고 1~50을 받으며, 벗어나면 400/`C001`로, 풀 수 없는 커서는 400/`C010`으로 거절한다. (MUST)

#### Scenario: size가 최댓값을 하나 넘는다

- **GIVEN** 회원이 로그인했다
- **WHEN** `size=51`로 쿠폰함을 조회한다
- **THEN** 400/`C001`을 받고 `error.data`에 `size`가 담긴다

#### Scenario: 풀 수 없는 커서를 보낸다

- **GIVEN** 회원이 로그인했다
- **WHEN** `cursor=abc`로 쿠폰함을 조회한다
- **THEN** 400/`C010`을 받고 `error.data`에 `cursor`가 담긴다
