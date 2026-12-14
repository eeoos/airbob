# 실행 도구 안내

## 배포와 검색 운영

| 파일 | 용도 |
|---|---|
| [deploy-oci.sh](deploy-oci.sh) | OCI 앱 배포. 기존 앱 중지, DB 마이그레이션, Kafka·Debezium 준비, 앱 상태 확인 순서로 실행한다. |
| [sync-oci-deployment-assets.sh](sync-oci-deployment-assets.sh) | 검토한 Compose·설정·마이그레이션과 이 표의 스크립트 5개를 배포 디렉토리에 동기화한다. |
| [preflight-reservation-inventory-cutover.sh](preflight-reservation-inventory-cutover.sh) | Flyway 실행 전에 예약 재고 전환 조건을 검사한다. 배포 과정에서 호출된다. |
| [init-ssl.sh](init-ssl.sh) | OCI 최초 인증서를 발급한다. 운영 Nginx 설정을 바꾸지 않고 임시 컨테이너를 정리한다. |
| [reindex-accommodations.sh](reindex-accommodations.sh) | 새 Elasticsearch 인덱스를 채우고 검증한 뒤 검색 alias를 전환한다. |

배포는 [OCI 운영 안내](../docs/operations/oci-deployment-runbook.md),
검색 복구는 [전체 재색인 절차](../docs/operations/logstash-reindex.md)를 따른다.
옛 CodeDeploy의 JAR 직접 실행·종료 스크립트와 ZIP 패키징 경로는 제거했다.

## 은퇴한 도구

B 데이터셋 복원·개발 환경 인수 도구(`*-growth-b-*.py`)와 AWS 성능 실험실 도구(`infra/aws/`의 실험실 스크립트, `load-test/`)는
2026-12-09에 저장소에서 은퇴했다. 보관 태그 `archive/aws-lab-20261209`([`fc1ed6a7`](https://github.com/eeoos/airbob/tree/fc1ed6a7e5b2736eccea39824bd632862f469e7b))에 있고,
재현은 각 기록에 남긴 앱·이미지·데이터셋 버전으로 한다. 운영 DNS를 관리하는 `infra/aws/foundation`·`infra/aws/dns` Terraform은
동결해 남겼고 CI 검사는 없다. 실행 도구(백엔드 준비 스크립트 등)는 태그에서 꺼내 쓴다.

## CI 검사 선택과 결과

- [ci/scope.py](ci/scope.py): 정확한 Git 변경 범위에서 앱·인프라 검사와 OCI 배포 여부를 고른다. 인프라 검사는 운영 MySQL 초기화 스크립트 검사([docker/mysql/tests/init-script-test.sh](../docker/mysql/tests/init-script-test.sh))다.
- [ci/check_result.py](ci/check_result.py): 선택한 모든 검사가 성공했는지 확인하는 필수 `CI result` 검사다.
- [ci/contracts.py](ci/contracts.py): 이미 적용된 Flyway 마이그레이션이 수정·삭제되면 `scope` 잡을 실패시킨다. 이 경우 `CI result`도 실패한다.
  - 로컬에서는 `--base <커밋> [--head <커밋>]`으로 과거 변경도 검사할 수 있다.
- [ci/commit_messages.py](ci/commit_messages.py): PR의 머지가 아닌 커밋이 [코딩 컨벤션의 커밋 메시지](../docs/development/coding-convention.md#커밋-메시지) 규칙의 제목 형식을 어기면 `scope` 잡을 실패시킨다.
  - PR에서만 돈다. 로컬에서는 `BASE_SHA=<커밋> [HEAD_SHA=<커밋>]`으로 검사할 수 있다.
- [ci/pr_report.py](ci/pr_report.py): PR 점검 보고서의 사실을 결정적으로 모은다. AI는 쓰지 않는다.
  - `tests`: `app` 잡에서 모든 모듈의 JUnit XML을 `test-summary.json`으로 요약한다.
    - 요약은 실패 메시지의 첫 줄(200자)만 남긴다. 빌드가 실패하면 `app` 잡이 그때까지 생성된 JUnit XML(실패 메시지 전체, 스택, 그 테스트 클래스의 표준 출력)을 `test-results-<sha>-<시도 번호>` 아티팩트로 14일 보관한다. 빌드는 첫 실패 뒤 새 태스크를 시작하지 않으므로 실패 시점까지 돈 테스트 태스크의 XML만 담긴다. 테스트 실패로 멈춘 빌드라면 그 테스트의 XML이 들어 있고, 생성된 XML이 없으면(예: 컴파일 실패) 아티팩트도 없다.
  - `facts`: `report` 잡에서 CI 잡 결과, 테스트, 바뀐 영역, 계약 신호를 `facts.json`과 `report.md`로 만든다. 계약 신호는 마이그레이션, 오류 코드, ArchUnit 동결, 설정, 빌드다.
  - 로컬에서는 `facts --base <커밋> --head <커밋> --out-dir <폴더>`로 과거 변경을 재현할 수 있다.
- [ci/pr_baseline.py](ci/pr_baseline.py): PR과 비교할 main 테스트 요약을 찾는다.
  - main 실행이 올린 `test-summary-<sha>`를 쓴다. PR base 커밋에 없으면 first-parent로 거슬러 올라가 가장 가까운 이전 main 커밋을 쓴다(최대 30개).
  - 보고서에는 "main 대비 테스트 증감"이 들어간다. 모듈별 증감, 사라진 클래스, 테스트가 줄어든 클래스, 새 클래스를 보여 주고, 감소에는 ⚠️를 단다.
  - PR base는 PR 아티팩트가 아니라 `workflow_run` 이벤트 값을 쓴다. 아티팩트의 base와 다르면 비교하지 않는다. 이 저장소의 main 실행이 만든 아티팩트만 쓴다.
  - 빌드 성공이 기록되지 않은 요약은 일부 모듈의 테스트만 담았을 수 있다. 빌드가 실패한 경우와 `build_outcome`이 없는 이전 형식이 여기에 해당한다. 그래서 PR과 main 어느 쪽이든 비교하지 않는다.
  - 가장 가까운 main 요약이 실패한 빌드의 것이면 더 이전 요약을 찾지 않고 비교하지 않는다. 요약 내용은 내려받은 뒤에야 알 수 있기 때문이다.
  - 찾지 못함·조회 실패·다운로드 실패도 구분해 표시한다.
- [ci/claude_review.py](ci/claude_review.py): `claude-review.yml`이 PR을 Claude로 리뷰하고 결과를 새 댓글로 단다.
  - git에서 리뷰 기준, `CLAUDE.md`, 바뀐 경로에 해당하는 `.claude/rules`, PR 설명, 커밋, diff, 바뀐 파일을 모은다.
    - 검사기(Spotless 설정, ArchUnit 규칙, 커밋 검사기, 훅)나 규칙 문서를 바꾼 PR에는 [코딩 컨벤션](../docs/development/coding-convention.md)도 싣는다(`CONVENTION_PATHS`). 다른 PR에는 싣지 않는다.
    - 기준과 규칙은 워크플로가 실행되는 main 커밋(`--criteria`)에서 읽는다. PR의 head나 base에서는 읽지 않아, PR이 자기를 리뷰할 기준을 약하게 바꿀 수 없다. 기준을 바꾸는 PR은 머지된 뒤부터 적용된다.
    - 워크플로(`workflow_run`)가 main의 이 스크립트를 실행하고, PR 커밋은 git 객체로만 읽는다. PR 설명은 GitHub API로 읽는다.
    - 지시와 기준·규칙은 시스템 프롬프트에, PR(제목과 설명, 커밋, diff, 바뀐 파일)은 리뷰할 자료로 사용자 메시지에 넣는다. PR 안의 문장이 기준처럼 읽히지 않게 하기 위해서다.
  - Messages API에 도구 없이 리뷰 요청을 한 번 보낸다(구조화 출력). 연결 오류와 일부 HTTP 오류(408·409·429·5xx)는 SDK가 최대 2회 재시도한다. 인증은 ID 페더레이션(GitHub OIDC)이다.
  - 응답을 받으면 토큰 수부터 실행 로그에 출력한다. 이어서 리뷰 본문을, 응답을 쓸 수 없으면(`max_tokens`, JSON 오류) 그 원문을 출력한다. 그래서 게시나 응답 처리가 실패해도 과금된 결과가 남는다.
    - 거절된 응답의 부분 출력은 Anthropic 안내대로 버리고, 거절 사유만 오류로 남긴다.
    - 모델 출력은 PR 내용을 인용할 수 있어서, 워크플로 명령을 멈춘(`::stop-commands::`) 상태로 출력한다. 게시 중에 잡이 종료돼도 남도록 바로 flush한다.
    - 토큰 정보를 읽지 못해도 꼬리말에 그 사실만 적고 게시한다.
    - 크기 한도로 리뷰를 건너뛸 때도 그 안내를 같은 방식으로 로그에 남긴다. 작성자는 판정할 본문을 PR 댓글이 아니라 이 로그에서 읽는다.
  - 로컬에서는 `--dry-run <파일>`로 보낼 요청을 파일로 확인할 수 있다. `--criteria`에는 main 커밋을 준다. `GITHUB_TOKEN`이 없으면 PR 설명은 비어 있다.
  - 설치할 패키지는 [ci/claude-review-requirements.txt](ci/claude-review-requirements.txt)에 버전과 해시로 고정한다. 버전을 올리거나 다시 만들 때는 저장소 루트에서 `printf 'anthropic==2.8.0\n' | uv pip compile - --universal --python-version 3.12 --generate-hashes --no-header -o scripts/ci/claude-review-requirements.txt`를 실행한다.
- [ci/pr_comment.py](ci/pr_comment.py): `pr-report.yml`(`workflow_run`)이 보고서를 PR 고정 댓글 하나로 만들거나 갱신한다.
  - 아티팩트는 데이터로만 다룬다. PR 번호, head 커밋, 저장소, 마커를 검증한 뒤 텍스트로 게시한다.

`ci.yml`은 CD가 읽기 권한으로 재사용하므로 PR 쓰기 권한을 요청하지 않는다. 그래서 역할을 나눈다.
- 수집: `ci.yml`의 `report` 잡(읽기 전용, `CI result`에 포함되지 않음)
- 게시: main의 `pr-report.yml`

`scripts/ci/test_*.py`는 `scope` 잡에서 매번 실행된다. 그중 [ci/test_workflows.py](ci/test_workflows.py)는 모든 GitHub Action의 SHA 고정, CI result의 검사 요구, CD가 테스트한 JAR·이미지 다이제스트로 배포하고 OCI 배포는 워크플로 토큰으로 GHCR만 읽는지, 빌드가 실패했을 때 JUnit XML을 올리는 단계의 실행 조건과 수집 경로를 확인한다.
[ci/test_claude_hooks.py](ci/test_claude_hooks.py)는 CI 스크립트가 아니라 Claude Code 훅(`.claude/hooks`)의 표시 파일, 체크아웃 순회, 검사 기록을 임시 저장소와 가짜 `gradlew`로 확인한다([Claude Code·Codex 설정 위치](../docs/development/agent-settings.md#worktree에서)).

PR과 main 배포는 같은 CI 정의를 사용한다. 전체 흐름은 [CI·CD 안내](../docs/operations/oci-deployment-runbook.md#ci와-cd의-역할)를 따른다.

`scripts/` 중 배포와 검색 운영 표의 5개 파일만 OCI CD 대상이다.
이 안내만 바뀌면 OCI 앱을 다시 배포하지 않는다. 당시 OCI ARM64 호스트에 Python 런타임을 설치한
일회성 도구(`scripts/archive/`)도 보관 태그로 옮겼다.
