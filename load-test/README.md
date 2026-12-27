# 쿠폰 발급 로컬 부하 측정

운영용 jar와 일회용 MySQL·Redis·쿠폰 전용 Redis·Kafka 컨테이너를 띄우고, 실제 발급 API(`POST /api/v1/coupons/{couponId}/issue`)에 k6로 부하를 보낸다. 쿠폰 발급 구조를 바꾸기 전과 뒤를 같은 도구와 환경으로 비교하려고 만들었다(`openspec/changes/archive/2026-12-25-coupon-redis-kafka-issuance`). 결과는 [쿠폰 발급 성능](../docs/performance/coupon.md)에 있다.

AWS 실험 도구와 발급 방식 다섯 개를 비교하던 도구는 은퇴했고 보관 태그 `archive/aws-lab-20261209`에만 있다. 여기 있는 것은 그 가운데 로컬 측정에 필요한 부분만 되살려 지금 API에 맞춘 것이다.

## 실행

macOS, Docker Desktop, Python 3이 필요하다. Python 패키지는 쓰지 않는다. 컨테이너 이미지는 미리 받아 둔 것만 쓰므로 다섯 개를 먼저 받는다. 앱의 기반 이미지는 `docker/app/Dockerfile`에 고정한 것이다.

```bash
for image in mysql:8.4.11 redis:7.2-alpine apache/kafka:3.7.0 grafana/k6:1.5.0 \
  "$(sed -n 's/^ARG APP_BASE_IMAGE=//p' docker/app/Dockerfile)"; do
  docker pull "$image"
done
./gradlew :core:core-api:bootJar
python3 -B load-test/k6/coupon/run_local_e2e.py smoke
python3 -B load-test/k6/coupon/run_local_e2e.py rejections spike-2000 --rounds 3
python3 -B load-test/k6/coupon/run_local_e2e.py spike-2000 spike-2000-everysec --rounds 3
python3 -B load-test/k6/coupon/run_local_e2e.py fault-app fault-redis fault-kafka fault-mysql
```

- 로컬 compose의 컨테이너와 데이터는 쓰지 않는다. 장애 시험도 이 실행이 만든 컨테이너만 멈춘다. 끝나면 이 실행이 만든 컨테이너와 네트워크만 지운다.
- 쿠폰 전용 Redis의 설정은 `docker-compose.oci.yml`의 `redis-coupon`과 같다. 앱이 빈 Redis에 붙어 발급이 멈춘 채 뜨므로, 도구가 재건 API를 불러 발급을 연다. 앱이 뜬 뒤 약 15초가 걸린다.
- k6는 앱과 같은 Docker 네트워크 안에서 컨테이너로 돈다. 호스트에서 보내면 Docker Desktop의 포트 전달이 먼저 한계에 닿아 초당 5,000건에서 연결이 끊긴다. 운영의 nginx와 바깥 네트워크는 거치지 않는다.
- 부하마다 이벤트를 새로 만들고 오늘 회차를 열어 쓴다. 회차의 발급은 한국 시간 01시부터 그날 안에만 열리므로 도구도 한국 시간 01:00~23:45에만 돈다. 이벤트를 켜려면 이미지가 있어야 하지만 이 환경에는 S3가 없어, 이미지 주소만 DB에 바로 넣는다.
- 측정하는 동안 Gradle 빌드처럼 무거운 작업을 함께 돌리지 않는다.
- 회원의 세션은 로그인 API를 거치지 않고 Redis에 바로 넣는다. 수만 번의 비밀번호 계산을 피하기 위해서다. 발급 요청의 세션 확인은 실제 경로를 그대로 지난다. 세션 저장 형식(`SessionRedisRepository`)이 바뀌면 `create_sessions`도 고친다.

| 부하 이름 | 내용 |
|---|---|
| `smoke` | 초당 10건 5초. 도구가 끝까지 도는지 확인 |
| `rejections` | 총수량 100에 200명, 이어 매진된 회차에 새 회원 1,000건, 이미 받은 회원 1,000건 |
| `spike-2000` | design의 목표 부하. 초당 100건 10초 → 2,000건 5초 → 100건 25초. 발급 결과 확인을 보내지 않아 2026-12-22 기준선과 조건이 같음 |
| `spike-2000-checks` | 발급 요청의 수와 속도는 `spike-2000`과 같고, 발급 부하보다 1초 늦게 같은 속도로, 회원마다 한 번씩 발급 결과(`GET /api/v1/coupons/{couponId}/issue`)를 확인. 발급 응답과 이어지지 않은 별도 부하라, 발급 요청이 밀리거나 빠지면 아직 요청하지 않은 회원도 확인함 |
| `spike-2000-everysec` | `spike-2000`과 같고 쿠폰 전용 Redis만 `appendfsync everysec`으로 바꿈. 앱과 컨테이너는 그대로 두고 설정만 바꾸므로 `spike-2000`과 한 번에 실행해 비교 |
| `fault-app`, `fault-redis`, `fault-kafka` | 목표 부하의 급증 도중(5,000건 확정 직후) 앱, 쿠폰 전용 Redis, Kafka를 강제 종료하고 바로 다시 시작 |
| `fault-mysql` | 같은 때 MySQL을 정상 종료하고 20초 뒤 다시 시작 |
| `spike-3000`, `spike-5000` | 급증만 초당 3,000건, 5,000건으로 바꾼 한계 시험 |
| `path-check` | 로그인하지 않은 요청을 초당 2,000건, 5,000건. DB와 Redis를 쓰지 않는 401로 발생기와 연결 경로의 여유를 확인 |

부하 값은 `k6/coupon/local-workloads.json`에 있다. 급증 시험은 예약 견적(`POST /api/v1/reservation-quotes`)을 초당 50건씩 함께 보내고, 앞에 다른 이벤트의 회차로 초당 100건 10초와 500건 10초를 보내 앱을 예열한다. 예열도 결과에 남지만 본 측정에 합치지 않는다. 장애 시험도 `spike-2000-checks`처럼 발급 결과를 확인한다.

장애 시험은 급증 뒤 초당 100건을 45초 동안 더 보낸다. 이어 새 회원으로 남은 재고를 모두 발급하고, 받은 회원 모두가 다시 요청한다. 보유 쿠폰이 총수량과 같고 다시 요청한 회원이 모두 중복으로 답을 받으면, 장애로 묶인 재고와 사라진 기록이 없는 것이다.

`vus`는 한 구간에서 동시에 기다릴 수 있는 요청 수이자 k6가 여는 연결 수다(`checkVus`는 확인 요청의 값). 앱(Tomcat)의 최대 연결 수가 기본값 8,192라서, 견적과 확인의 연결까지 더한 합이 이를 넘으면 발급과 무관한 대기가 생긴다. 도구가 시작할 때 검사한다. 발급 결과를 확인하는 부하는 `spike-2000`보다 `vus`가 작다. 요청이 두 배라 `vus`가 크면 k6가 앱과 나눠 쓰는 CPU를 다 써서 발생기가 제시간에 움직이지 못했다. 앱이 느려져 기다리는 요청이 `vus`를 넘으면 못 보낸 요청으로 드러난다. 같은 이유로 `k6Environment`에서 k6의 메모리 회수를 덜 자주 하게 한다(`GOGC`).

## 결과

`build/k6/coupon-local/<실행 시각>/`에 남는다. 커밋하지 않는다.

| 파일 | 내용 |
|---|---|
| `environment.json` | 커밋, jar 해시, 이미지, 설정, 호스트, 함께 떠 있던 컨테이너 |
| `results.json` | 측정마다의 요청, 응답 시간, DB 사용, 초과·중복, 판정 |
| `<측정 이름>/client.json`, `k6.log` | k6 요약과 실패한 응답, 201이나 503/`CP012`를 받은 회원의 순서와 시각 |
| `<측정 이름>/samples.json` | DB 커넥션과 호스트 자원의 표본 |
| `app.log` | 앱의 시작 로그와 경고·오류 |

- **응답 시간**: 요청을 시작한 구간 기준이고 연결을 기다린 시간까지 센다. 30초가 넘으면 응답 없음(`no_response`)이다.
- **못 보낸 요청**: 동시에 기다리는 요청이 구간의 `vus`를 넘어 k6가 보내지 못한 수다. 앱이 느려서 생기므로 무효가 아니라 목표 미달이다.
- **답한 발급의 유실**: 201을 받은 회원 가운데 저장 대기가 빈 뒤에도 보유 쿠폰이 없는 수다. 저장은 응답 뒤에 일어나므로 쿠폰 전용 Redis의 저장 대기가 빌 때까지(최대 180초) 기다린 다음 센다. 503/`CP015`를 받은 회원은 저장됐을 수도 아닐 수도 있어 유실로 세지 않는다.
- **`CP012`를 받은 회원에게 저장**: 503/`CP012`는 발급되지 않았다는 답이라, 이 답을 받은 회원에게 보유 쿠폰이 있으면 목표 미달이다. 한 번만 요청하는 새 회원만 대조한다.
- **저장 지연**: 확정 시각(`member_coupon.issued_at`)부터 저장 시각(`created_at`)까지다. 확정은 응답보다 앞서고 저장 시각은 앱이 INSERT를 보내기 직전이라, INSERT와 커밋에 걸린 시간은 들어 있지 않다. 요청을 보낸 구간별로 나눈다.
- **발급이 쓰는 DB 커넥션**: 쿠폰 테이블을 건드린 열린 트랜잭션을 0.25초마다 MySQL에서 센 값이다. 저장 소비자와 쿠폰의 주기 작업도 센다. 목표는 급증 앞뒤와 밀린 저장이 끝날 때까지의 표본 모두에서 가장 큰 값으로 판정한다. 요청이 밀리면 앱의 지표 API도 함께 밀려 앱에서는 재지 않는다.
- **거절의 DB 사용**: MySQL의 문장 집계에서 `coupon`과 `member_coupon`을 쓴 문장이 0개인지로 판정한다. 발급은 요청 스레드가 아닌 가상 스레드에서 돌아 앱의 요청당 SQL 지표에 잡히지 않는다. 요청당 트랜잭션 수도 남기지만 앱 전체에서 센 값이라 주기 작업이 조금 섞인다. 견적을 함께 보내는 부하에서는 발급의 몫을 가를 수 없어 남기지 않는다.
- **장애 시험**: 응답 시간과 실패한 응답은 목표로 판정하지 않고 기록만 한다. `savedAfterRecoverySeconds`는 다시 뜬 구성 요소가 응답하기 시작한 때부터, 그때까지 확정된 발급이 모두 저장될 때까지다. `acknowledgedUnsaved`는 201을 받았지만 멈춘 순간 저장 전이던 발급 수이고, 0이면 확인하려던 상황이 만들어지지 않은 것이라 무효다. 멈추라고 명령한 시각(`stopRequestedAtEpochMs`)이 급증 구간 밖이어도 무효다. `longestSecondsWithoutSuccess`는 201이 가장 오래 끊긴 시간이고, 다시 나오지 않으면 부하가 끝난 시각까지 센다. 컨테이너를 멈추는 동안에는 DB 커넥션과 CPU를 재지 않는다.
- **버려진 연결**: `droppedConnections`는 앱의 연결 대기열(Tomcat `accept-count`)이 넘쳐 커널이 버린 연결 요청 수다. 버려진 쪽은 1초 넘게 지나서야 연결을 다시 시도하므로 응답 시간의 꼬리가 길어진다. 목표로 판정하지 않고 기록만 한다.
- **CPU**: `cpuCores`는 단계 전체의 평균 코어 수다. 발생기, 앱, DB가 한 컴퓨터를 나눠 쓰므로 `host`의 CPU 값과 함께 본다.
- **무효**: 발생기가 제시간에 움직이지 못했거나(요청을 보내지 않는 초당 20번의 박동이 하나라도 빠지거나 p99 100ms보다 늦음), 호스트 여유 메모리가 10%보다 적었거나, 관측이 끊겼거나(커넥션 표본이 없는 구간, 201을 받은 회원의 기록 누락 포함), 로그인 실패나 없는 회차처럼 부하와 관계없는 발급 응답이 섞인 측정이다. 무효인 측정도 지우지 않고 남긴다.

## 테스트

```bash
python3 -B -m unittest discover -s load-test/k6/test -p 'test_*.py'
# 호스트에 k6가 있을 때
k6 run --no-usage-report load-test/k6/test/coupon-benchmark-fixture-test.js
```

CI에서는 돌지 않으므로 도구를 고치면 직접 돌린다.
