# AI가 만든 변경을 검증하는 장치

airbob의 코드 변경과 PR 상당수는 AI 코딩 에이전트(Claude Code)가 작성한다. 이 문서는 그 결과물을 무엇으로
검증하는지 정리한다. 원칙은 하나다.

**AI의 설명("통과했다", "안전하다")을 믿지 않고, 테스트·계약 검사·측정이 만든 사실로 확인한다.**

다른 AI의 리뷰도 같은 원칙을 따른다. 지적은 코드를 읽거나 재현해 사실로 확인한 뒤에만 고친다.

## 검증 흐름

```
편집 ─ 컴파일 훅 ─ 응답 종료 전 테스트 훅 ─ Codex 리뷰 ─ PR CI ─ PR 점검 보고서·Claude 리뷰 ─ CI result(필수) ─ main CD
       (로컬)       (로컬, 변경 영역)       (로컬, push 전) (계약 검사, 빌드·테스트, ArchUnit, REST Docs)
```

- 로컬 훅은 에이전트가 편집할 때마다 바로 실패를 돌려준다. 그래서 컴파일 오류나 깨진 테스트가 PR까지 가지 않는다.
- 기계로 확인할 수 없는 결함은 두 단계 AI 리뷰가 찾는다. 먼저 작성자와 계열이 다른 Codex가 push 전에 보고, PR을 연 뒤 Claude가 다시 본다. 방식과 판정은 [AI 리뷰 기록](ai-review-log.md)에 있다.
- PR CI는 사람과 AI의 변경을 구분하지 않고 같은 검사를 한다.
- main CD는 같은 CI 정의를 다시 실행한 뒤에만 배포한다.

## 장치 목록

| 단계 | 장치 | 종류 | 실패하면 |
|---|---|---|---|
| 편집 직후 | `.claude/hooks/compile-on-edit.sh`: 편집한 Java 파일을 Spotless로 포매팅하고, 그 파일이 속한 모듈의 소스셋을 컴파일한다. 파일이 속한 체크아웃(워크트리 포함)에서 돈다 | 테스트 | 에이전트에 컴파일 오류를 돌려준다 |
| 응답 종료 전 | `.claude/hooks/test-before-stop.sh`: 편집 도구로 파일을 고친 세션만, 그 세션의 작업 폴더가 속한 체크아웃(워크트리 포함)에서 커밋하지 않은 변경이 있는 영역의 테스트와 ArchUnit, 바뀐 모듈의 `spotlessCheck`(포매팅 설정이 바뀌면 모든 모듈)를 실행한다. 같은 코드 상태는 세션마다 한 번 검사한다([설정 위치](agent-settings.md#worktree에서)) | 테스트 | 에이전트가 작업을 끝내지 못한다 |
| push 전 | Codex 리뷰(`.claude/skills/pr-ai-review`): 작성자와 계열이 다른 모델이 브랜치 diff를 [리뷰 기준](code-review.md)에 따라 리뷰한다 | 리뷰 | 작성자가 지적을 검증해 고치거나 사유를 남긴다 |
| PR CI | `scripts/ci/contracts.py`: 적용된 Flyway 마이그레이션의 수정·삭제 | 계약 검사 | CI 실패 |
| PR CI | `scripts/ci/commit_messages.py`: PR의 머지가 아닌 커밋의 제목 형식([코딩 컨벤션](coding-convention.md#커밋-메시지)) | 계약 검사 | CI 실패 |
| PR CI | `scripts/ci/scope.py`와 `check_result.py`: 변경에 맞는 검사를 고르고, 선택한 검사가 실패·취소·누락되면 필수 검사 `CI result`를 실패시킨다 | 계약 검사 | CI 실패 |
| PR CI | 테스트 1,968개: core-api 1,865, API 문서 85, client 모듈 18 (2026-11-24 기준) | 테스트 | CI 실패 |
| PR CI | ArchUnit: 엄격 계층 규칙, 동결 규칙(기록된 위반 외에 새 위반이 생기면 실패), 코드·이름 규칙, 테스트 분류(`context` 태그)([코딩 컨벤션](coding-convention.md)) | 계약 검사 | CI 실패 |
| PR CI | Spotless `spotlessCheck`: 네이버 컨벤션 포매팅과 lint([코딩 컨벤션](coding-convention.md)) | 계약 검사 | CI 실패 |
| PR CI | Spring REST Docs(`restDocsTest`·`restDocsCoverageTest`·`asciidoctor`): 모든 `/api/v1` API와 핸들러가 읽는 요청 입력의 문서화(`ApiDocumentationCoverageTest`), 문서에 없는 요청·응답 필드, 없는 스니펫 include, 공통 오류 일괄 검사(`CommonErrorsDocumentationTest`), `bootJar`의 문서 포함 | 계약 검사 | CI 실패 |
| PR CI | 쿼리 수 고정 테스트: 예약 상세 SQL 1개(`ReservationPaymentReadQueryIntegrationTest`), 숙소 상세 쿼리 수 등 | 측정 | CI 실패 |
| PR CI | 배포 계약 테스트: `OciDeploymentContractTest`, `MessagingDeploymentContractTest`, 운영 Dockerfile의 다이제스트 고정, 모든 GitHub Action의 SHA 고정과 CD가 테스트한 JAR·이미지 다이제스트로 배포하는지(`scripts/ci/test_workflows.py`), MySQL 초기화 스크립트(`docker/mysql/tests/init-script-test.sh`) | 계약 검사 | CI 실패 |
| PR 댓글 | PR 점검 보고서(`scripts/ci/pr_report.py`, `pr_baseline.py`, `pr_comment.py`): CI 잡 결과, 모듈별 테스트, main 대비 테스트 증감, 계약 신호(마이그레이션·오류 코드·ArchUnit·설정·빌드), 바뀐 영역 | 측정 | 표시만 한다(⚠️) |
| PR 댓글 | Claude 리뷰(`.github/workflows/claude-review-request.yml` → `claude-review.yml`, `scripts/ci/claude_review.py`, main의 코드와 기준으로): 초안이 아닌 PR에 `claude-review` 라벨을 붙일 때 리뷰하고 요약 댓글을 단다. 작성자가 PR을 만들 때 붙인다 | 리뷰 | 표시만 한다. 작성자가 검증해 [AI 리뷰 기록](ai-review-log.md)에 판정을 남긴다 |

에이전트가 따를 영역 불변식은 `CLAUDE.md`와 `.claude/rules/*.md`에 둔다. 위 장치들은 그 불변식 중 기계로 확인할 수 있는 부분을 강제한다.
에이전트 도구의 읽기·쓰기 제한, 훅의 설정 위치, 받아들인 한계는 [Claude Code·Codex 설정 위치](agent-settings.md)에 있다.
PR 보고서의 구조는 [실행 도구 안내](../../scripts/README.md#ci-검사-선택과-결과)를 본다.

## 실제로 잡거나 바로잡은 사례 (2026-11)

| 사례 | AI가 한 일 | 확인한 방법 | 결과 |
|---|---|---|---|
| 보관 부하 테스트 해시 | PR #218에서 보관 스크립트 2개의 클래스 이름을 새 경로로 고쳐, 원본을 그대로 두는 계약을 깼다 | 당시에는 검사가 없어 사람이 발견했다 → `contracts.py`를 추가했다 | #219에서 원복했다. #218 시점 코드를 검사하면 불일치 2개로 실패하는 것을 재현했다 |
| "API 키가 오류 로그에 남는다" | 코드만 읽고 위험을 추정했다 | 연결 실패·호스트 없음·4xx·5xx를 임시 테스트로 재현해 실제 예외 메시지를 확인했다 | 주장이 틀렸다. Spring이 URL의 쿼리 문자열을 지우기 때문이다. 바로 정정했다 |
| 지오코딩 `formattedAddress` | 항상 null이라고 추정했다 | 실제 응답 형태의 JSON으로 테스트했다 | 사실로 확인했고, 쓰이지 않는 필드라 삭제했다(#219) |
| spring-cloud-aws 설정 키 | `cloud.aws.*` 키가 적용되지 않는다고 추정했다 | jar의 설정 메타데이터와 바이트코드를 확인했다. 프로필 4개를 환경변수가 있을 때와 없을 때로 바인딩하는 임시 테스트를 돌렸다 | 키를 옮기고, 빈 기본값을 둬서 지금 동작을 그대로 유지했다(#219) |
| 간헐 테스트 실패 | 전체 빌드에서 한 클래스의 테스트 20개가 실패했다 | 그 클래스만 다시 실행하고, 전체 빌드도 다시 돌렸다 | 테스트용 Redis 연결 문제로 판정했다. 변경과 무관하다는 근거를 PR에 남겼다 |
| 패키지 구조 이전(PR 20여 개) | 대량의 클래스 이동과 계층 정리 | 테스트, ArchUnit, OpenAPI 스냅샷이 그대로인지 확인했다 | 동결 위반이 35/26/14에서 0/2/0으로 줄었다. 스냅샷은 바뀌지 않았다 |
| PR 점검 보고서 봇 | 봇 자체를 AI가 작성했다 | 단위 테스트 50개를 만들고, 실제 과거 PR(#217~#220)로 재현했다 | 이력에서 기대한 판정(모듈 추가, API 변경, 해시 불일치)을 확인했다 |
| 테스트 증감의 비교 기준 | #222에서 main 대비 테스트 증감을 추가하면서, 신뢰 경계를 PR head 검증까지만 생각하고 PR 아티팩트가 보낸 base 값을 그대로 믿었다 | Codex가 커밋을 리뷰했다(지적 7건). 작성자가 지적마다 코드로 확인해 판정했다 | 오탐 0건. 실제 결함 3건(빌드 실패를 테스트 삭제로 표시, PR이 고른 비교 기준, 잘못된 JSON이 댓글 게시를 막음)을 포함해 6건을 고쳤다 |

## 비어 있는 곳

- **오류 코드:** API별 오류 표는 테스트가 확인한 오류만 싣고, 서비스가 던질 수 있는 예외가 모두 표에 있는지 잇는 검사는 없다.
- **요청 본문 필드:** 입력 목록 검사는 요청 본문이 있는지만 비교한다. 테스트가 보내지 않는 새 선택 필드는 REST Docs도 이 검사도 잡지 못한다.
- **문서의 코드 경로:** 문서 속 코드 경로와 클래스 이름이 실제와 맞는지 확인하는 검사가 없다. 패키지 이동 뒤 끊긴 링크를 사람이 읽다가 발견했다.
- **부하 테스트 결과:** 결과를 문서 표로 옮기는 일을 사람이 한다. 표의 숫자가 원본 측정값과 맞는지 확인하는 장치도 없다.

## 작업 원칙

- PR에는 실행 결과를 남긴다: 테스트 수, 실패 0, REST Docs 문서 생성(`restDocsTest`·`restDocsCoverageTest`·`asciidoctor`) 결과, 측정값. "확인했다"는 말만 남기지 않는다.
- 추정은 추정이라고 쓴다. 확인한 뒤 틀렸으면 바로잡는다(위 사례).
- 계약을 바꾸는 결정(API, DB, 잠금 순서)은 사람이 한다.
- 검증 장치도 코드다. 테스트하고, 과거 이력으로 재현해 본 뒤 도입한다.
