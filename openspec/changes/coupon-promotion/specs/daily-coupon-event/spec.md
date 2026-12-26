## REMOVED Requirements

### Requirement: 활성 ADMIN만 이벤트 기본값과 이벤트 캠페인을 다룬다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-management`의 "활성 ADMIN만 이벤트를 관리한다"가 이어받는다.

### Requirement: 이벤트는 정해진 기본값을 가진 채 꺼져 있다

**Reason**: 미리 정해 둔 이벤트가 없어지고 관리자가 이벤트를 만든다.

**Migration**: `promotion-management`의 "이벤트를 만들면 꺼진 채로 ID를 돌려준다"를 따른다. 예전 기본값은 옮기지 않는다.

### Requirement: 기본값 수정은 보낸 필드만 바꾼다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-management`의 "이벤트 수정은 보낸 필드만 바꾼다"가 이어받는다. 켜짐 필드는 `enabled`에서 `is_active`로 바뀐다.

### Requirement: 기본값의 필드 범위를 검사한다

**Reason**: 이름 앞에 날짜를 붙이지 않아 247자 제한이 필요 없다.

**Migration**: `promotion-management`의 "이벤트의 필드 범위를 검사한다"가 이어받고 쿠폰 이름은 255자까지 받는다.

### Requirement: 발급 시각은 한국 시간의 시·분·초로 주고받는다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-management`의 "이벤트의 날짜와 시각은 한국 값으로 주고받는다"가 이어받는다.

### Requirement: 이벤트를 열 수 없는 기본값은 거절한다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-management`의 "회차를 열 수 없는 이벤트 값은 거절한다"가 이어받는다.

### Requirement: 바꾼 기본값은 아직 캠페인이 없는 날부터 적용한다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-management`의 "바꾼 값은 아직 만들지 않은 회차부터 적용한다"가 이어받는다.

### Requirement: 기본값 조회는 적용이 시작되는 날짜를 알려 준다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-management`의 "관리자 상세는 수정이 적용되기 시작하는 날짜를 알려 준다"가 이벤트 기간을 더해 이어받는다.

### Requirement: 켜져 있으면 그날의 캠페인을 기본값으로 만든다

**Reason**: 이벤트마다 기간이 생기고 이름 앞에 날짜를 붙이지 않는다.

**Migration**: `promotion-daily-coupons`의 "켜진 이벤트의 오늘 회차를 이벤트 값으로 만든다"와 "이벤트 기간의 날에만 회차를 만든다"가 이어받는다.

### Requirement: 이벤트 캠페인이 이미 있는 날에는 만들지 않는다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "회차가 이미 있는 날에는 만들지 않는다"가 이벤트마다 이어받는다.

### Requirement: 지운 이벤트 캠페인은 다시 만든다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "지운 오늘 회차는 다시 만든다"가 이어받는다.

### Requirement: 동시에 확인해도 하루에 하나만 만든다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "동시에 확인해도 이벤트의 하루에 회차는 하나다"가 이어받는다.

### Requirement: 그날의 활성 이벤트 캠페인은 재고를 준비해 공개한다

**Reason**: 이벤트를 끄면 미리 만든 회차도 열지 않기로 했다.

**Migration**: `promotion-daily-coupons`의 "켜진 이벤트의 활성 회차만 그날 재고를 준비한다"를 따른다. 특별한 날만 열려면 이벤트를 켠다.

### Requirement: 준비하지 못하면 발급 시작 전까지 다시 시도한다

**Reason**: 관리자가 늦게라도 열 수 있게 한다.

**Migration**: `promotion-daily-coupons`의 같은 이름의 요구사항이 이어받고, 앱이 스스로 늦게 열지 않는 것은 그대로다.

### Requirement: 끄면 새로 만들지 않고 이미 있는 캠페인은 그대로 둔다

**Reason**: 끄면 화면과 발급이 함께 멈추기로 했다.

**Migration**: `promotion-management`의 "끄면 화면과 발급이 함께 멈춘다"와 "다시 켜면 남은 수량과 시간만큼 이어서 발급한다"를 따른다.

### Requirement: 발급 시작 1시간 전에도 준비되지 않았으면 운영자에게 한 번 알린다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "발급 시작 1시간 전에도 준비되지 않으면 이벤트마다 한 번 알린다"가 이어받는다.

### Requirement: 회원은 이벤트 날짜마다 한 장씩 받는다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "회원은 회차마다 한 장씩 받는다"가 이어받는다.

### Requirement: 기본값으로 만든 쿠폰은 예약하는 날을 기준으로 그날에만 쓴다

**Reason**: 쓸 수 있는 날을 이벤트마다 사용 일수로 정한다.

**Migration**: `promotion-daily-coupons`의 "쿠폰은 받은 날을 포함해 사용 일수만큼 쓴다"를 따른다. 예전과 같게 하려면 `usable_days`를 1로 둔다.

### Requirement: 관리자는 이벤트 캠페인을 날짜로 조회한다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "관리자는 이벤트의 회차를 날짜로 조회한다"가 이어받는다. 주소는 `GET /api/v1/admin/promotions/{promotionId}/coupons`다.

### Requirement: 이벤트 캠페인의 조회 기간은 31일까지다

**Reason**: 이벤트가 여러 개가 되고 쿠폰의 상위로 옮겨져 이 명세를 없앤다.

**Migration**: `promotion-daily-coupons`의 "회차의 조회 기간은 31일까지다"가 이어받는다.
