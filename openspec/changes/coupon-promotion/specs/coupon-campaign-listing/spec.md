## REMOVED Requirements

### Requirement: 공개된 캠페인만 목록에 나온다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "목록에는 켜져 있고 끝나지 않은 이벤트가 나온다"와 "상세는 이벤트와 오늘 회차를 함께 돌려준다"를 따른다.

### Requirement: 시작 전, 매진, 이미 받은 캠페인도 목록에 나온다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "목록에는 켜져 있고 끝나지 않은 이벤트가 나온다"를 따른다.

### Requirement: 발급 시작 전이면 언제나 UPCOMING이다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "회차의 상태는 저장된 발급으로 정한다"가 이어받는다.

### Requirement: 매진 표시는 총수량이 모두 저장된 뒤 바뀐다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "회차의 상태는 저장된 발급으로 정한다"가 이어받는다.

### Requirement: 돌아온 재고가 있으면 매진으로 보이지 않는다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "회차의 상태는 저장된 발급으로 정한다"가 이어받는다.

### Requirement: 발급 저장소가 멈춰도 목록을 조회할 수 있다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "발급 저장소가 멈춰도 이벤트를 조회할 수 있다"가 이어받는다.

### Requirement: 발급 시작이 늦은 캠페인부터 나온다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: 이벤트 목록의 순서는 `promotion-viewing`의 "목록은 노출 순서대로 나온다"를 따른다.

### Requirement: 커서로 다음 캠페인을 이어 읽는다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: 이벤트 목록은 수가 적어 나누지 않는다.

### Requirement: 목록의 크기와 커서를 검사한다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: 이벤트 목록은 `size`와 `cursor`를 받지 않는다.

### Requirement: total_quantity는 남은 수량이 아니라 총수량이다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "상세는 이벤트와 오늘 회차를 함께 돌려준다"가 이어받는다.

### Requirement: 목록의 시각은 UTC로 응답한다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "상세는 이벤트와 오늘 회차를 함께 돌려준다"가 이어받는다.

### Requirement: 목록은 로그인 여부와 관계없이 같은 기준으로 보인다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "이벤트 조회는 로그인 여부와 관계없이 같다"가 이어받는다.

### Requirement: 목록은 이벤트 날짜로 이벤트 캠페인을 구분하게 한다

**Reason**: 모든 쿠폰이 이벤트에 속해 구분할 것이 없다.

**Migration**: 이벤트 상세의 `coupon.event_date`를 쓴다.

### Requirement: 세션을 확인할 수 없어도 목록을 조회할 수 있다

**Reason**: 쿠폰 목록 `GET /api/v1/coupons`를 없앤다.

**Migration**: `promotion-viewing`의 "이벤트 조회는 로그인 여부와 관계없이 같다"가 이어받는다.
