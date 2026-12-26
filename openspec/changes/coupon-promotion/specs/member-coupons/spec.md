## ADDED Requirements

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

## REMOVED Requirements

### Requirement: 쿠폰함의 크기와 커서를 검사한다

**Reason**: 쿠폰 목록이 없어져 그 목록의 커서를 다루는 시나리오가 성립하지 않는다.

**Migration**: "쿠폰함의 size와 cursor를 검사한다"가 이어받는다. `size`의 범위와 오류 코드는 그대로다.
