## Purpose

관리자가 쿠폰 이벤트를 만들고 조회·수정하고, 이미지를 올리고, 켜고 끄는 기능이다. 이벤트를 끄고 켤 때 회원의 화면과 발급이 어떻게 멈추고 이어지는지도 다룬다. 이벤트는 여러 개를 함께 운영하며, 날마다 여는 회차는 다루지 않는다.

## ADDED Requirements

### Requirement: 활성 ADMIN만 이벤트를 관리한다

이벤트 만들기, 목록·상세 조회, 수정, 이미지 업로드, 회차 조회, 회차 미리 만들기 API(`/api/v1/admin/promotions` 아래 모두)는 요청마다 활성 ADMIN인지 확인해, 세션이 없거나 활성 회원이 아니면 401/`M004`, ADMIN이 아니면 403/`M006`으로 다른 검사보다 먼저 거절한다. (MUST)

#### Scenario: 로그인하지 않고 부른다

- **GIVEN** 세션이 없다
- **WHEN** 일곱 API를 각각 부른다
- **THEN** 모두 401/`M004`를 받는다

#### Scenario: 일반 회원이 잘못된 값으로 이벤트를 켠다

- **GIVEN** 활성 MEMBER로 로그인했고 꺼진 이벤트가 있다
- **WHEN** `{"is_active":true,"total_quantity":0}`으로 수정을 요청한다
- **THEN** 400이 아니라 403/`M006`을 받고 이벤트는 꺼진 그대로다

### Requirement: 이벤트를 만들면 꺼진 채로 ID를 돌려준다

이벤트 만들기 API(`POST /api/v1/admin/promotions`)는 이벤트를 꺼진 상태로 만들고 201과 `data.id`로 답한다. `is_active`는 받지 않으며, 보내면 등록되지 않은 필드로 보고 400/`C001`로 거절한다. (MUST)

#### Scenario: 올바른 값으로 만든다

- **GIVEN** 활성 ADMIN으로 로그인했다
- **WHEN** 필수 필드를 조건에 맞게 채워 이벤트를 만든다
- **THEN** 201과 숫자 `data.id`를 받는다
- **AND** 관리자 상세 조회에서 `is_active=false`, `image_url=null`이고 회원 이벤트 목록에는 나오지 않는다

#### Scenario: 만들면서 켜려고 한다

- **WHEN** 관리자가 나머지는 올바르고 `is_active=true`를 넣은 만들기를 요청한다
- **THEN** 400/`C001`을 받고 `error.data`에 `is_active`가 담기며 이벤트는 만들어지지 않는다

### Requirement: 이벤트에 필요한 필드가 빠지면 거절한다

만들기 요청에 `name`, `coupon_name`, `start_date`, `discount_type`, `discount_value`, `total_quantity`, `issue_start_time`, `issue_end_time`, `usable_days` 중 하나라도 없거나 null이면 400/`C001`로 거절하고 `error.data`에 그 필드를 담는다. `description`, `end_date`, `display_order`, `min_payment_price`, `max_discount_amount`는 생략할 수 있다. (MUST)

#### Scenario: 쿠폰 이름을 빠뜨린다

- **WHEN** 관리자가 `coupon_name`만 뺀 만들기를 요청한다
- **THEN** 400/`C001`을 받고 `error.data`에 `coupon_name`이 담기며 이벤트는 만들어지지 않는다

#### Scenario: 선택 필드를 모두 뺀다

- **WHEN** 관리자가 필수 필드만 채워 만들기를 요청한다
- **THEN** 201을 받고, 상세 조회에서 `description`, `min_payment_price`, `max_discount_amount`는 null이다

### Requirement: 이벤트의 필드 범위를 검사한다

만들기와 수정은 UTF-16 기준으로 `name`과 `coupon_name`은 비어 있지 않은 255자까지, `description`은 1,000자까지 받는다. `discount_value`, `total_quantity`, `max_discount_amount`는 1 이상, `min_payment_price`와 `display_order`는 0 이상, `usable_days`는 1~365여야 한다. 어기면 400/`C001`로 거절하고 `error.data`에 그 필드를 담는다. (MUST)

#### Scenario: 쿠폰 이름이 255자와 256자다

- **WHEN** 관리자가 `coupon_name`이 255자인 만들기와 256자인 만들기를 각각 요청한다
- **THEN** 앞은 201을, 뒤는 400/`C001`을 받고 `error.data`에 `coupon_name`이 담긴다

#### Scenario: 이벤트 이름이 공백뿐이다

- **WHEN** 관리자가 `name`이 공백 세 칸인 만들기를 요청한다
- **THEN** 400/`C001`을 받고 `error.data`에 `name`이 담긴다

#### Scenario: 사용 일수가 경계를 벗어난다

- **WHEN** 관리자가 `usable_days`가 0, 1, 365, 366인 만들기를 각각 요청한다
- **THEN** 1과 365는 201을, 0과 366은 400/`C001`을 받고 `error.data`에 `usable_days`가 담긴다

#### Scenario: 총수량이 0이고 최소 결제 금액이 음수다

- **WHEN** 관리자가 `total_quantity=0`인 만들기와 `min_payment_price=-1`인 만들기를 각각 요청한다
- **THEN** 둘 다 400/`C001`을 받고 `error.data`에 각각 `total_quantity`와 `min_payment_price`가 담긴다

### Requirement: 회차를 열 수 없는 이벤트 값은 거절한다

만들기와, 보낸 값을 기존 값과 합친 수정 결과에서 정률 할인 값이 100을 넘거나, 발급 시작이 01:00:00보다 이르거나, 발급 시작이 발급 종료와 같거나 늦거나, 종료일이 시작일보다 이르면 400/`CP013`으로 거절하고 아무것도 바꾸지 않는다. (MUST)

#### Scenario: 정액 할인을 종류만 정률로 바꾼다

- **GIVEN** 이벤트가 `discount_type=FIXED_AMOUNT`, `discount_value=5000`이다
- **WHEN** 관리자가 새 이름과 `discount_type=PERCENTAGE`만 보내 수정한다
- **THEN** 400/`CP013`을 받고 이름과 할인 종류는 모두 이전 그대로다

#### Scenario: 발급 시작이 01시 경계에 있다

- **WHEN** 관리자가 `issue_start_time`이 `01:00:00`인 만들기와 `00:59:59`인 만들기를 각각 요청한다
- **THEN** 앞은 201을, 뒤는 400/`CP013`을 받는다

#### Scenario: 발급 시작과 종료가 같다

- **WHEN** 관리자가 `issue_start_time`과 `issue_end_time`이 모두 `12:00:00`인 만들기를 요청한다
- **THEN** 400/`CP013`을 받는다

#### Scenario: 하루짜리 이벤트와 거꾸로 된 기간을 만든다

- **WHEN** 관리자가 시작일과 종료일이 모두 2026년 12월 25일인 만들기와, 종료일이 시작일보다 하루 이른 만들기를 각각 요청한다
- **THEN** 앞은 201을, 뒤는 400/`CP013`을 받는다

### Requirement: 이벤트의 날짜와 시각은 한국 값으로 주고받는다

`start_date`와 `end_date`는 한국 날짜 `YYYY-MM-DD`로, `issue_start_time`과 `issue_end_time`은 한국 시간의 `HH:mm` 또는 `HH:mm:ss`로 받아 `HH:mm:ss`로 답하며, 다른 형식은 400/`C004`로 거절하고 `error.data`에 그 필드를 담는다. (MUST)

#### Scenario: 초를 생략한다

- **WHEN** 관리자가 `{"issue_start_time":"13:00"}`으로 수정한다
- **THEN** 200을 받고 다시 조회하면 `issue_start_time="13:00:00"`이다

#### Scenario: 24시와 없는 날짜를 보낸다

- **WHEN** 관리자가 `{"issue_end_time":"24:00"}`과 `{"end_date":"2027-02-30"}`으로 각각 수정한다
- **THEN** 둘 다 400/`C004`를 받고 `error.data`에 각각 `issue_end_time`과 `end_date`가 담기며 기존 값은 그대로다

### Requirement: 상시 이벤트의 종료일은 9999-12-31이다

끝을 정하지 않는 상시 이벤트의 `end_date`는 `9999-12-31`이고 응답에도 그대로 나온다. 만들 때 `end_date`를 생략하거나 null로 보내면 이 값을 가지며, 종료일을 정한 이벤트도 이 값으로 수정하면 상시 이벤트가 된다. (MUST)

#### Scenario: 종료일 없이 만든다

- **WHEN** 관리자가 `end_date`를 뺀 만들기와 null로 보낸 만들기를 각각 요청한다
- **THEN** 둘 다 201을 받고 상세 조회의 `end_date`는 `9999-12-31`이다

#### Scenario: 종료일을 정했다가 상시로 되돌린다

- **GIVEN** 종료일이 12월 31일인 이벤트가 있다
- **WHEN** 관리자가 `{"end_date":"9999-12-31"}`로 수정한다
- **THEN** 200이고 `end_date`는 `9999-12-31`이다
- **AND** 이벤트가 켜져 있으면 1월 1일에도 회차가 만들어진다

### Requirement: 관리자는 모든 이벤트를 조회한다

관리자 목록(`GET /api/v1/admin/promotions`)은 꺼졌거나 끝난 것을 포함한 모든 이벤트를 회원 목록과 같은 순서로 나누지 않고 돌려주고, 관리자 상세(`GET /api/v1/admin/promotions/{promotionId}`)는 이벤트의 모든 값과 `applies_from`을 돌려준다. 없는 이벤트는 404/`CP020`, 숫자가 아닌 ID는 400/`C004`다. (MUST)

#### Scenario: 꺼진 이벤트와 끝난 이벤트가 있다

- **GIVEN** 켜진 이벤트, 꺼진 이벤트, 종료일이 어제인 이벤트가 하나씩 있다
- **WHEN** 관리자가 관리자 목록을 조회한다
- **THEN** 200이고 세 이벤트가 `is_active`, `start_date`, `end_date`, `display_order`와 함께 모두 나온다

#### Scenario: 없는 이벤트를 조회하고 수정한다

- **WHEN** 관리자가 없는 ID로 상세 조회, 수정, 이미지 업로드를 각각 요청한다
- **THEN** 모두 404/`CP020`을 받는다

### Requirement: 관리자 상세는 수정이 적용되기 시작하는 날짜를 알려 준다

관리자 상세의 `applies_from`은 지금 이벤트 값으로 회차를 만들 수 있는 첫 한국 날짜다. 이벤트 기간 밖의 날, 회차가 이미 있는 날, 이벤트의 발급 시작을 지난 오늘은 건너뛰며, 그런 날이 없으면 null이다. 이벤트가 꺼져 있어도 같은 방법으로 정한다. (MUST)

#### Scenario: 오늘과 내일의 회차가 이미 있다

- **GIVEN** 한국 시간으로 12월 28일 09시이고, 상시 이벤트의 28일과 29일 회차가 있고 30일 회차는 없다
- **WHEN** 관리자가 상세를 조회한다
- **THEN** 200이고 `applies_from`은 `2026-12-30`이다

#### Scenario: 오늘 회차가 없고 발급 시작 시각이 됐다

- **GIVEN** 한국 시간으로 12월 28일 12시 정각이고, 발급 시작이 12:00:00인 이벤트의 회차가 28일 이후로 없다
- **WHEN** 관리자가 상세를 조회한다
- **THEN** 200이고 `applies_from`은 `2026-12-29`다

#### Scenario: 시작 전인 이벤트와 마지막 날의 회차가 만들어진 이벤트다

- **GIVEN** 오늘이 12월 28일이고, 시작일이 1월 1일인 이벤트와 종료일이 오늘이며 오늘 회차가 있는 이벤트가 있다
- **WHEN** 관리자가 두 이벤트의 상세를 조회한다
- **THEN** `applies_from`은 차례로 `2027-01-01`과 null이다

### Requirement: 이벤트 수정은 보낸 필드만 바꾼다

이벤트 수정 API(`PATCH /api/v1/admin/promotions/{promotionId}`)는 값을 보낸 필드만 바꾸고 생략하거나 null로 보낸 필드는 기존 값을 유지하며, 200과 함께 수정한 뒤의 이벤트를 관리자 상세와 같은 모양으로 답한다. (MUST)

#### Scenario: 종료일을 null로 보낸다

- **GIVEN** 종료일이 12월 31일인 이벤트가 있다
- **WHEN** 관리자가 `{"end_date":null,"total_quantity":200}`으로 수정한다
- **THEN** 200이고 `end_date`는 `2026-12-31` 그대로, `total_quantity`는 200이다

#### Scenario: 두 관리자가 서로 다른 필드를 동시에 고친다

- **WHEN** 한 관리자는 `total_quantity`를, 다른 관리자는 `name`을 동시에 수정해 둘 다 200을 받는다
- **THEN** 다시 조회하면 두 변경이 모두 남아 있다

### Requirement: 바꾼 값은 아직 만들지 않은 회차부터 적용한다

쿠폰 이름, 할인 조건, 총수량, 발급 시각, 사용 일수를 바꿔도 이미 만들어진 회차는 바뀌지 않고 그 뒤에 만드는 회차부터 새 값을 쓴다. 이벤트 이름, 설명, 이미지, 노출 순서는 바로 회원 화면에 보인다. (MUST)

#### Scenario: 오늘 회차가 있을 때 수량과 이벤트 이름을 바꾼다

- **GIVEN** 켜진 이벤트의 오늘 회차가 총수량 100으로 준비됐다
- **WHEN** 관리자가 이벤트의 `total_quantity`를 200으로, `name`을 새 이름으로 바꿔 200을 받는다
- **THEN** 회원 상세의 이벤트 이름은 새 이름이고 `coupon.total_quantity`는 100 그대로다
- **AND** 다음 날 만들어지는 회차의 총수량은 200이다

### Requirement: 기간을 바꿔 이미 만든 회차를 기간 밖에 남기지 않는다

`start_date`나 `end_date`를 바꾼 결과 이미 만든 회차의 날짜가 이벤트 기간을 벗어나면 409/`CP022`로 거절하고 아무것도 바꾸지 않는다. (MUST)

#### Scenario: 오늘 끝나게 한다

- **GIVEN** 상시 이벤트에 오늘까지의 회차만 있다
- **WHEN** 관리자가 `end_date`를 어제로 보낸 뒤 오늘로 다시 보낸다
- **THEN** 처음에는 409/`CP022`를, 다음에는 200을 받고 내일부터 회차가 만들어지지 않는다

#### Scenario: 미리 만든 회차보다 앞에서 끝낸다

- **GIVEN** 1월 1일 회차를 미리 만든 이벤트가 있다
- **WHEN** 관리자가 `end_date`를 12월 31일로 보내고, 1월 1일 회차를 지운 뒤 다시 보낸다
- **THEN** 처음에는 409/`CP022`를, 다음에는 200을 받는다

### Requirement: 노출 순서를 생략하면 맨 뒤에 놓인다

만들 때 `display_order`를 생략하면 지금 있는 이벤트의 가장 큰 값보다 1 큰 값을 가진다. 같은 값을 여러 이벤트가 가져도 거절하지 않는다. (MUST)

#### Scenario: 순서를 생략하고 만든다

- **GIVEN** `display_order`가 1과 5인 이벤트가 있다
- **WHEN** 관리자가 `display_order` 없이 이벤트를 만든다
- **THEN** 201을 받고 새 이벤트의 `display_order`는 6이다

#### Scenario: 이미 있는 순서로 바꾼다

- **GIVEN** `display_order`가 1과 5인 이벤트가 있다
- **WHEN** 관리자가 뒤 이벤트의 `display_order`를 1로 수정한다
- **THEN** 200을 받고 두 이벤트의 `display_order`는 모두 1이다

### Requirement: 이벤트 이미지는 한 장이고 새로 올리면 바뀐다

이미지 업로드 API(`POST /api/v1/admin/promotions/{promotionId}/image`)는 multipart의 `image` 하나를 받아 200과 `data.image_url`로 답한다. 숙소 이미지와 같게 JPEG와 PNG만 10MB까지 받고, 지원하지 않는 형식은 400/`I003`으로 거절한다. 이미 이미지가 있으면 새것으로 바꾼다. (MUST)

#### Scenario: 처음 올리고 다시 올린다

- **GIVEN** 이미지가 없는 이벤트가 있다
- **WHEN** 관리자가 PNG를 올린 뒤 JPEG를 올린다
- **THEN** 둘 다 200과 서로 다른 `data.image_url`을 받고, 상세의 `image_url`은 나중 것이다

#### Scenario: 이미지가 아닌 파일을 올린다

- **GIVEN** 이미지가 있는 이벤트가 있다
- **WHEN** 관리자가 텍스트 파일을 `image`로 올린다
- **THEN** 400/`I003`을 받고 이벤트의 이미지는 그대로다

### Requirement: 이미지가 없으면 켤 수 없다

이미지가 없는 이벤트를 `is_active=true`로 바꾸는 수정은 409/`CP021`로 거절하고, 함께 보낸 다른 필드도 바꾸지 않는다. (MUST NOT)

#### Scenario: 이미지 없이 켠다

- **GIVEN** 이미지가 없는 꺼진 이벤트가 있다
- **WHEN** 관리자가 새 이름과 `is_active=true`를 보내 수정한다
- **THEN** 409/`CP021`을 받고 이름은 그대로이며 이벤트는 꺼져 있다

#### Scenario: 이미지를 올린 뒤 켠다

- **GIVEN** 이미지가 없어 켜기를 거절당한 이벤트가 있다
- **WHEN** 관리자가 이미지를 올린 뒤 `{"is_active":true}`로 수정한다
- **THEN** 200을 받고 회원 이벤트 목록에 나온다

### Requirement: 끄면 화면과 발급이 함께 멈춘다

이벤트를 끄는 수정이 200으로 끝난 뒤에는 회원 목록에 나오지 않고 회원 상세는 404/`CP020`이며, 그 이벤트의 어느 회차도 새로 발급하지 않는다. (MUST)

#### Scenario: 발급 중에 끈다

- **GIVEN** 켜진 이벤트의 오늘 회차가 발급 기간 안이고 재고가 남았다
- **WHEN** 관리자가 이벤트를 꺼 200을 받은 뒤, 받은 적 없는 회원이 목록과 상세를 조회하고 오늘 회차의 발급을 요청한다
- **THEN** 목록에는 이 이벤트가 없고, 상세는 404/`CP020`, 발급은 404/`CP001`을 받는다

#### Scenario: 끄기와 발급이 겹친다

- **GIVEN** 발급 기간 안이고 재고가 남은 회차에 여러 회원의 요청이 이어지고 있다
- **WHEN** 관리자의 끄기가 그 사이에 200으로 끝난다
- **THEN** 끄기가 끝난 뒤에 보낸 요청은 하나도 201을 받지 않는다
- **AND** 그 전에 201을 받은 발급은 모두 쿠폰함에 한 장씩 저장된다

#### Scenario: 다른 이벤트는 그대로다

- **GIVEN** 켜진 이벤트 두 개의 오늘 회차가 모두 발급 기간 안이고 재고가 남았다
- **WHEN** 관리자가 하나를 끈 뒤 받은 적 없는 회원이 다른 이벤트의 회차에 발급을 요청한다
- **THEN** 201을 받는다

### Requirement: 다시 켜면 남은 수량과 시간만큼 이어서 발급한다

껐던 이벤트를 다시 켜면 준비했던 회차는 재고를 다시 준비하지 않아도 원래 발급 종료까지 이어서 발급하며, 끄기 전의 발급은 총수량과 회원당 한 장에 그대로 세어진다. (MUST)

#### Scenario: 일부가 발급된 뒤 껐다가 켠다

- **GIVEN** 총수량 100인 오늘 회차에서 70명이 받은 뒤 이벤트를 껐다가 발급 종료 전에 다시 켰다
- **WHEN** 이미 받은 회원 한 명과 받은 적 없는 회원 31명이 발급을 요청한다
- **THEN** 이미 받은 회원은 409/`CP003`을, 받은 적 없는 회원은 30명이 201을, 1명이 409/`CP002`를 받는다

#### Scenario: 발급 시작 전에 껐다가 시작한 뒤 켠다

- **GIVEN** 준비된 오늘 회차의 발급 시작 전에 이벤트를 끄고, 발급 시작 시각이 지난 뒤 다시 켰다
- **WHEN** 받은 적 없는 회원이 발급을 요청한다
- **THEN** 201을 받는다

#### Scenario: 꺼진 동안 발급 종료가 지난다

- **GIVEN** 이벤트가 꺼진 동안 오늘 회차의 발급 종료 시각이 지났다
- **WHEN** 관리자가 이벤트를 켠 뒤 받은 적 없는 회원이 그 회차에 발급을 요청한다
- **THEN** 404/`CP001`을 받는다

### Requirement: 끄거나 켜지 못하면 아무것도 바꾸지 않는다

발급 저장소가 응답하지 않아 준비된 회차를 멈추거나 다시 열 수 없으면 켜고 끄는 수정은 503/`CP012`로 답하고 이벤트를 이전 상태로 두며, 사람이 손대지 않아도 발급은 이전 상태를 따르게 된다. (MUST)

#### Scenario: 발급 저장소가 멈춘 동안 끈다

- **GIVEN** 켜진 이벤트의 오늘 회차가 발급 기간 안이고 발급 저장소가 멈춰 있다
- **WHEN** 관리자가 이벤트를 끄려 한다
- **THEN** 503/`CP012`를 받고 관리자 상세의 `is_active`는 true 그대로다
- **AND** 발급 저장소가 살아난 뒤 다시 끄면 200을 받는다

#### Scenario: 끄다가 중간에 실패한다

- **GIVEN** 회차를 멈춘 뒤 이벤트를 저장하기 전에 장애로 끄기가 실패했다
- **WHEN** 장애가 풀린 뒤 관리자가 아무것도 하지 않고, 받은 적 없는 회원이 거듭 발급을 요청한다
- **THEN** 이벤트는 켜진 그대로이고 결국 201을 받는다
