# current-member-profile Specification

## Purpose

로그인한 회원이 자기 계정 정보와 역할을 확인하는 조회다. 화면은 이 응답으로 로그인 상태를 확인하고 역할에 맞는 메뉴를 보여 준다. 관리자 API를 쓸 권한은 이 응답이 아니라 각 요청에서 서버가 정한다.

## Requirements

### Requirement: 로그인 회원 조회는 회원의 현재 역할을 함께 응답한다

`GET /api/v1/auth/me`의 200 응답은 세션 회원의 `id`, `email`, `nickname`과 함께 조회 시점의 역할을 `role`에 `MEMBER` 또는 `ADMIN`으로 담는다. (MUST)

#### Scenario: 일반 회원이 조회한다

- **GIVEN** 역할이 `MEMBER`인 활성 회원이 로그인해 있다
- **WHEN** 회원이 `GET /api/v1/auth/me`를 호출한다
- **THEN** 200이고 `data`는 그 회원의 `id`, `email`, `nickname`과 `role="MEMBER"`다

#### Scenario: 관리자가 조회한다

- **GIVEN** 역할이 `ADMIN`인 활성 회원이 로그인해 있다
- **WHEN** 회원이 `GET /api/v1/auth/me`를 호출한다
- **THEN** 200이고 `data`는 그 회원의 `id`, `email`, `nickname`과 `role="ADMIN"`이다

#### Scenario: 로그인한 동안 역할이 바뀐다

- **GIVEN** `MEMBER`인 회원과 `ADMIN`인 회원이 각각 로그인한 뒤, 두 회원의 역할이 서로 반대로 바뀌었다
- **WHEN** 두 회원이 다시 로그인하지 않고 같은 세션으로 `GET /api/v1/auth/me`를 호출한다
- **THEN** 둘 다 200이고 `role`은 각각 바뀐 뒤의 값인 `ADMIN`과 `MEMBER`다

### Requirement: 회원을 확인하지 못하면 역할을 응답하지 않는다

세션이나 활성 회원을 확인하지 못한 `GET /api/v1/auth/me`는 회원 정보와 역할 없이 오류로 응답한다. (MUST)

#### Scenario: 유효한 세션이 없다

- **WHEN** 세션 쿠키 없이, 또는 무효한 세션으로 `GET /api/v1/auth/me`를 호출한다
- **THEN** 401/`M004`이고 `data`는 `null`이다

#### Scenario: 세션 회원이 활성 상태가 아니다

- **GIVEN** 로그인한 회원이 탈퇴 또는 휴면 상태가 되었고 세션은 남아 있다
- **WHEN** 그 세션으로 `GET /api/v1/auth/me`를 호출한다
- **THEN** 401/`M004`이고 `data`는 `null`이다

#### Scenario: 저장소 장애로 확인할 수 없다

- **GIVEN** 세션 저장소나 MySQL을 읽을 수 없다
- **WHEN** 로그인한 회원이 `GET /api/v1/auth/me`를 호출한다
- **THEN** 500/`C003`이고 `data`는 `null`이다

### Requirement: 관리자 API의 권한은 요청마다 서버가 확인한다

관리자 API(`/api/v1/admin/**`)는 앞서 응답한 `role`과 관계없이 요청 시점의 회원 역할로 권한을 판정한다. (MUST)

#### Scenario: 관리자로 응답받은 뒤 권한이 회수된다

- **GIVEN** 회원이 `GET /api/v1/auth/me`에서 `role="ADMIN"`을 받은 뒤 역할이 `MEMBER`로 바뀌었다
- **WHEN** 그 회원이 같은 세션으로 관리자 API를 호출한다
- **THEN** 403/`M006`으로 거절된다

#### Scenario: 일반 회원으로 응답받은 뒤 관리자가 된다

- **GIVEN** 회원이 `GET /api/v1/auth/me`에서 `role="MEMBER"`를 받은 뒤 역할이 `ADMIN`으로 바뀌었다
- **WHEN** 그 회원이 같은 세션으로 관리자 API를 호출한다
- **THEN** 권한 때문에 거절되지 않고 200을 받는다
