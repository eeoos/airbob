---
status: accepted
---

# 초과 발급을 발급 번호와 유니크 키로 방지

발급을 Redis에서 확정하면([0001](0001-coupon-issuance-redis-kafka.md)) Redis가 틀렸을 때 DB가 마지막으로 초과 발급을 막아야 한다. Redis가 1번부터 총수량까지 발급 번호를 하나씩 주고, `member_coupon`에 총수량 이하의 번호만 저장하며 `UNIQUE(coupon_id, 발급 번호)`를 둔다. 재고를 한 장씩 행으로 두던 `coupon_issue_unit`은 없앤다.

재고 행을 유지하고 저장할 때마다 하나씩 지우는 방법도 검토했다. 그러면 발급 한 건에 재고 행 잠금·삭제와 저장이 모두 필요하지만, 번호와 유니크 키로는 INSERT 한 번이면 된다.
