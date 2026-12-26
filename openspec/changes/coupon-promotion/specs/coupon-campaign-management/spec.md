## REMOVED Requirements

### Requirement: 활성 ADMIN만 캠페인을 관리한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 "활성 ADMIN만 회차를 관리한다"가 이어받는다.

### Requirement: 캠페인을 만들면 ID를 돌려준다

**Reason**: 쿠폰을 직접 만드는 API를 없앤다.

**Migration**: `promotion-daily-coupons`의 "특정 날짜의 회차를 이벤트 값과 다르게 미리 만든다"와 "미리 만드는 회차의 날짜와 값을 검사한다"를 따른다.

### Requirement: 재고를 준비하기 전에는 회원에게 보이지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-viewing`의 "상세는 이벤트와 오늘 회차를 함께 돌려준다"와 `coupon-issuance`의 "없거나 숨긴 캠페인은 같은 응답으로 거절한다"를 따른다.

### Requirement: 생성에 필요한 필드가 빠지면 거절한다

**Reason**: 쿠폰을 직접 만드는 API를 없앤다.

**Migration**: `promotion-daily-coupons`의 "특정 날짜의 회차를 이벤트 값과 다르게 미리 만든다"와 "미리 만드는 회차의 날짜와 값을 검사한다"를 따른다.

### Requirement: 이름과 설명의 길이를 검사한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-management`의 "이벤트의 필드 범위를 검사한다"와 `promotion-coupon-management`의 "설정 수정은 값의 범위를 검사한다"가 이어받는다.

### Requirement: 할인 값, 수량, 금액의 범위를 검사한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-management`의 "이벤트의 필드 범위를 검사한다"와 `promotion-coupon-management`의 "설정 수정은 값의 범위를 검사한다"가 이어받는다.

### Requirement: 최대 할인액 0은 받지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-management`의 "이벤트의 필드 범위를 검사한다"와 `promotion-coupon-management`의 "설정 수정은 값의 범위를 검사한다"가 이어받는다.

### Requirement: 정률 할인은 100을 넘을 수 없다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-management`의 "회차를 열 수 없는 이벤트 값은 거절한다"와 `promotion-coupon-management`의 "설정 수정은 기간의 순서와 할인율을 검사한다"가 이어받는다.

### Requirement: 발급 기간과 사용 기간의 순서를 검사한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-management`의 "회차를 열 수 없는 이벤트 값은 거절한다"와 `promotion-coupon-management`의 "설정 수정은 기간의 순서와 할인율을 검사한다"가 이어받는다.

### Requirement: 사용 종료가 발급 종료와 같아도 받는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-management`의 "회차를 열 수 없는 이벤트 값은 거절한다"와 `promotion-coupon-management`의 "설정 수정은 기간의 순서와 할인율을 검사한다"가 이어받는다.

### Requirement: 요청의 시각은 오프셋을 반영해 UTC로 다룬다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 "설정 수정의 시각은 UTC 마이크로초로 다룬다"가 이어받는다.

### Requirement: 시각은 마이크로초로 반올림한 값으로 검사하고 저장한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 "설정 수정의 시각은 UTC 마이크로초로 다룬다"가 이어받는다.

### Requirement: 없는 캠페인을 관리하려 하면 거절한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 "없는 회차를 관리하려 하면 거절한다"가 이어받는다.

### Requirement: 설정 수정은 보낸 필드만 바꾼다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 수정한 뒤의 최종 설정이 조건을 어기면 아무것도 바꾸지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 발급이 시작된 뒤에도 이름과 설명은 고칠 수 있다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 발급이 시작된 뒤에는 회원에게 불리하게 바꿀 수 없다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 발급이 시작된 뒤에는 발급 종료를 앞당기는 것만 할 수 있다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 기존과 같은 발급 시작 시각은 변경으로 보지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 총수량은 발급 시작 전에만 바꿀 수 있다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다. 재고를 준비한 적 없는 회차는 시작 시각이 지나도 고칠 수 있게 한다.

**Migration**: `promotion-coupon-management`의 "재고를 준비한 적 없는 회차는 시작 시각이 지나도 고치고 지울 수 있다"를 더해 이어받는다.

### Requirement: 수량 변경은 목표 총수량으로 바꾼다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 수량 변경의 총수량은 필수이고 양수다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 같은 총수량은 변경으로 보지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 재고 준비에 성공하면 시작 시각부터 총수량만큼 발급한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 준비할 수 없는 상태면 재고를 준비하지 않는다

**Reason**: 꺼진 이벤트의 회차는 준비하지 않게 한다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 재고 준비를 다시 불러도 재고가 늘지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 재고 준비가 중간에 실패하면 다시 준비할 수 있다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 시작 전 수정이 끝날 때까지 발급을 닫는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 시작 전 수정이 중간에 실패해도 저절로 다시 열린다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 캠페인은 발급 시작 전에만 지울 수 있다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다. 재고를 준비한 적 없는 회차는 시작 시각이 지나도 고칠 수 있게 한다.

**Migration**: `promotion-coupon-management`의 "준비한 회차는 발급 시작 전에만 지울 수 있다"가 이어받는다.

### Requirement: 저장되기 전의 발급도 발급 내역으로 본다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 동시에 한 수정이 서로를 조용히 지우지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 재고 준비와 겹친 수량 변경과 삭제가 어긋난 재고를 남기지 않는다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.

### Requirement: 저장할 수 있는 범위를 벗어난 시각은 거절한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 "설정 수정의 시각은 UTC 마이크로초로 다룬다"가 이어받는다.

### Requirement: 캠페인을 만들 때 이벤트 날짜를 정할 수 있다

**Reason**: 쿠폰을 직접 만드는 API를 없앤다.

**Migration**: `promotion-daily-coupons`의 "특정 날짜의 회차를 이벤트 값과 다르게 미리 만든다"와 "미리 만드는 회차의 날짜와 값을 검사한다"를 따른다.

### Requirement: 이벤트 캠페인의 발급은 이벤트 날짜의 01시 이후에 시작한다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 "회차의 발급은 이벤트 날짜의 01시 이후에 시작해 그날 끝난다"가 이어받는다.

### Requirement: 한 이벤트 날짜에는 캠페인을 하나만 만든다

**Reason**: 쿠폰을 직접 만드는 API를 없앤다.

**Migration**: `promotion-daily-coupons`의 "특정 날짜의 회차를 이벤트 값과 다르게 미리 만든다"와 "미리 만드는 회차의 날짜와 값을 검사한다"를 따른다.

### Requirement: 이벤트 날짜는 만든 뒤 바꿀 수 없다

**Reason**: 모든 쿠폰이 이벤트의 회차가 되어 이 명세를 없앤다.

**Migration**: `promotion-coupon-management`의 같은 이름의 요구사항이 이어받는다.
