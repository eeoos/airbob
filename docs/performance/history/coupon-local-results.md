# 쿠폰 SKIP LOCKED 구현과 로컬 반복 측정

측정일: 2026-10-09~11. 환경은 `local`이다. AWS 및 운영 트래픽에서 측정한 결과가 아니다.

## 후보별 풀 격리 수준을 맞춘 시나리오 재검증 · 2026-10-10~11

앱 1개·풀 10·동일 V30 JAR에서 5가지 방식 × 8개 시나리오 × 5회 반복을 완료했다.
RR 후보는 RR 기본 풀, RC 후보는 RC 기본 풀을 사용하고 후보마다 실제 연결 10개를 확인했다.
200회 본 측정 중 유효 168회, 지연·처리율을 포함한 전체 기준 통과 155회다.
32회는 호스트 압력 또는 부하 생성 누락으로 무효였으며, 유효하지만 기준에 실패한 실행은 13회다.
워밍업 200회는 본 측정에 합산하지 않았다.

| 방식 | 400 RPS·60초 통과 / 유효 / 전체 | 650 RPS·60초 통과 / 유효 / 전체 | 1,000 RPS·5초 급증 포함 시나리오 통과 / 유효 / 전체 |
|---|---:|---:|---:|
| 조건부 UPDATE | 0 / 4 / 5 | 0 / 0 / 5 | 0 / 0 / 5 |
| 대리 키 RR | 5 / 5 / 5 | 3 / 3 / 5 | 2 / 3 / 5 |
| 대리 키 RC | 4 / 5 / 5 | 3 / 3 / 5 | 1 / 3 / 5 |
| 복합 키 RR | 4 / 4 / 5 | 4 / 5 / 5 | 0 / 1 / 5 |
| 복합 키 RC | 5 / 5 / 5 | 4 / 4 / 5 | 0 / 2 / 5 |

400 RPS에서 조건부 UPDATE의 유효 4회는 모두 p95 기준에 실패했다(1,021~1,324ms).
대리 키 RR은 5회 모두 통과했고 p95는 12.35~141.04ms였다.
조건부 UPDATE에서는 매회 `coupon/PRIMARY` 잠금 대기가 관측됐고,
같은 400 RPS의 SKIP LOCKED 네 후보에서는 행 잠금 대기가 0회였다.
공유 카운터 경합을 제거한 효과는 확인했지만, 이 수치로 최대 처리량 개선율을 만들지는 않는다.

키와 격리 수준 사이에서는 사전 합의한 반복 지연 개선 기준을 충족한 비교가 없었다.
현재 기본값인 **대리 키 RR을 유지**한다. 이것이 가장 빠르다는 판정은 아니며,
650 RPS와 급증 구간의 무효 실행 때문에 단일 후보의 안정적 한계 처리량도 확정하지 않는다.
급증 구간은 마지막 응답이 끝나는 시간까지 포함한 처리율을 사용하므로,
모든 요청을 보냈고 p95가 낮아도 별도 구간 처리율 기준에 실패할 수 있다.

본 측정 실제 요청은 2,756,721건이며 성공 발급 2,384,285건, 품절 249,975건,
중복 요청 거절 122,461건이다. 초과 발급·중복 소유·재고 유실·예상 외 응답과
관측된 교착 상태는 0건이다. 예정 요청 2,812,500건과 실제 요청 차이는 55,779건이며,
`dropped_iterations` 합계 55,766건과의 13건 차이도 원본 그대로 보존했다.
실행 경계의 정확한 차이 원인은 별도 규명하지 않았으며, 완료 요청의 서버·클라이언트 수는 일치했다.

마지막 측정과 임시 자원 정리는 완료됐지만 자동 후처리 프로세스가 사라져 집계·개발 컨테이너 복구가
남아 있었다. 원본 완료 결과와 정리 기록으로 상태를 확인한 뒤 기존 컨테이너 11개를 복구했다.
상위 프로세스 종료 원인과 5회차 종료 코드는 미확인으로 남겼고 복구 전 상태도 보존했다.

[전체 결과와 해석](coupon-matched-isolation-2026-10-10.md),
[정합성·설정·복구 검증](https://github.com/eeoos/airbob/blob/a10b89a1bfdc173f3f327ed4657a1df2db14d2cd/docs/performance/results/coupon-matched-isolation-2026-10-10/validation.json),
[회차별 집계](https://github.com/eeoos/airbob/blob/a10b89a1bfdc173f3f327ed4657a1df2db14d2cd/docs/performance/results/coupon-matched-isolation-2026-10-10/comparison.json).

## 이전 비교와 해석 범위

공용 RR 풀에서 RC 트랜잭션을 실행한 과거 비교에는 격리 수준 변경·복구 비용이 포함됐다.
후보별 풀 기본값을 맞춘 위 재검증과 합산하지 않는다.
로컬 호스트 압력 때문에 무효인 실행을 DB의 처리량 한계로 해석하지 않는다.

- [풀 크기 비교](coupon-pool-sizing-2026-10-10.md)
- [API 분리 후 비교](coupon-api-native-2026-10-10.md)
- [급증·품절·중복 요청 시나리오](coupon-scenarios-2026-10-10.md)
- [AWS 비교 결과](../coupon.md)

과거 회차별 표·SQL 계측·실행 순서는 [전체 기록](https://github.com/eeoos/airbob/blob/a10b89a1bfdc173f3f327ed4657a1df2db14d2cd/docs/performance/coupon-skip-locked-local-results.md)에 보존했다.

## 당시 발급 비교 계약

아래 계약은 V30 당시의 발급 비교 실험에 해당한다. 재현은
[과거 실행 가이드](https://github.com/eeoos/airbob/blob/fc1ed6a7e5b2736eccea39824bd632862f469e7b/load-test/k6/coupon/MEASUREMENT.md)에 기록된 소스·이미지와 별도 V30 DB를 사용한다.
현재 앱에서는 아래 전략별 발급 API와 조회 비교 API, 실험 전용 프로필을 모두 제거했다.

| 식별자 | 재고 방식 | 격리 수준 |
|---|---|---|
| `db` | 조건부 UPDATE·공유 카운터 | RR |
| `skip_surrogate_rr` | 대리 키 unit | RR |
| `skip_surrogate_rc` | 대리 키 unit | RC |
| `skip_composite_rr` | 복합 키 unit | RR |
| `skip_composite_rc` | 복합 키 unit | RC |

- 쿠폰 생성 시 전략을 고정하고 `/api/v2/coupons/{couponId}/issue/{strategy}`에서 같은 전략만 허용한다.
- 토큰 검증은 업무 트랜잭션 밖에서 수행한다. 전략 일치는 별도 라우팅 조회 없이 업무 조회 결과로 검증한다.
- 조건부 UPDATE 기준선의 첫 DB 연산은 UPDATE다. SKIP LOCKED의 공유 잠금을 공통 전처리로 추가하지 않는다.
- 비교할 때 앱·데이터·부하 조건을 고정하고 후보별 실제 풀 격리 수준을 기록한다.
- 준비는 bounded JDBC 다중 INSERT, 발급 unit 조회·삭제는 Spring Data JPA native query를 사용한다.

이전 구현 계획은 [측정 당시 보관본](https://github.com/eeoos/airbob/blob/a10b89a1bfdc173f3f327ed4657a1df2db14d2cd/docs/performance/coupon-skip-locked-benchmark-plan.md)에 남겼다.
