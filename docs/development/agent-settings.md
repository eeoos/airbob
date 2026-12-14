# Claude Code·Codex 설정 위치

이 저장소는 AI 코딩 도구 두 가지를 쓴다. Claude Code는 작업을 하고, Codex CLI는 push 전 리뷰([AI 리뷰 기록](ai-review-log.md))에만 쓴다. 두 도구는 설정 파일을 따로 읽으므로, 이 문서는 어떤 제한과 자동 검사가 어느 파일에 있는지 적는다. 값은 각 파일이 기준이다.

Claude Code는 2.1.325 이상을 쓴다. 그 전 버전은 세션이 하위 폴더로 `cd`하면 상대 경로 deny·ask 규칙(`Read(./.env)`, `Edit(.codex/**)`)이 프로젝트를 덮지 못한다(공식 변경 기록 2.1.325). Codex 프로필의 `/**` 패턴은 macOS에서만 동작한다. Linux의 Codex 샌드박스는 루트(`/`)에서 시작하는 패턴을 거부해 명령을 실행하지 못한다.

## 규칙별 위치

| 규칙 | Claude Code (`.claude/`) | Codex (`.codex/config.toml`의 `airbob-readonly` 프로필) |
|---|---|---|
| `.env`, `.env.*`, `secrets/` 읽기 금지 | `settings.json`의 `permissions.deny`. 샌드박스 안의 명령에도 적용된다 | `/**` 기준이라 작업 폴더 밖의 파일도 막는다 |
| `~/.ssh`, `~/.aws` 읽기 금지 | `settings.json`의 `permissions.deny`(Read 도구)와 `sandbox.filesystem.denyRead`(샌드박스 안의 명령) | 같은 프로필 |
| 쓰기 범위 | 프로젝트 폴더(기본 허용)와 `sandbox.filesystem.allowWrite`의 `/tmp` | 쓰기 금지(`:read-only` 확장) |
| `.codex/`는 마음대로 고치지 못함 | `settings.json`의 `permissions.ask`(Edit·Write 도구는 사용자에게 물음. `Edit(.codex/**)`는 어느 깊이의 `.codex/`에도 맞아 메인 폴더 세션이 worktree의 `.codex/`를 고칠 때도 물음)와 `sandbox.filesystem.denyWrite`(샌드박스 안의 명령은 쓰지 못함) | 쓰기 금지 |
| 네트워크 | `settings.json`의 `sandbox.network.allowedDomains`(GitHub, Maven·Gradle 레지스트리) | 샌드박스에서 도는 로컬 명령만 막음. 웹 검색 같은 Codex 자체 도구는 따로 설정되어 막지 않음 |
| Java 파일을 고치면 포매팅과 컴파일 | `settings.json`의 `hooks.PostToolUse`, `hooks/compile-on-edit.sh` | 없음 |
| 파일을 고친 세션은 끝내기 전 바뀐 영역의 테스트와 `spotlessCheck` | `settings.json`의 `hooks.Stop`, `hooks/test-before-stop.sh` | 없음 |
| Codex 리뷰 명령 | `skills/pr-ai-review/SKILL.md` | - |

Codex 리뷰는 `codex exec -c default_permissions="airbob-readonly"`로 프로필을 고른다. `-s`(`--sandbox`) 옵션을 주면 Codex가 프로필 전체를 무시해 `.env`가 읽힌다. 프로필 파일이 없는 체크아웃에서는 `default_permissions requires a [permissions] table` 오류로 멈추고, 제한 없이 돌지는 않는다.

## 저장소 밖의 파일

사람마다 다르고 커밋하지 않는다.

| 파일 | 이 저장소와의 관계 |
|---|---|
| `.claude/settings.local.json` | 개인 설정. 샌드박스 안의 Gradle이 쓰는 별도 홈(`GRADLE_USER_HOME`)과, 샌드박스 밖에서 도는 `gh *`를 여기에 둔다. |
| `~/.codex/config.toml` | 이 저장소가 신뢰(`trust_level = "trusted"`)로 등록돼 있어야 `.codex/config.toml`이 읽힌다. 전역 값이 `sandbox_mode = "danger-full-access"`, `approval_policy = "never"`라서, 이 저장소에서 Codex의 제한은 `.codex/config.toml`의 프로필뿐이다. |
| 루트 `gradle.properties` | 로컬 JDK 경로(`org.gradle.java.installations.paths`). `git worktree add`가 가져오지 않으므로 worktree를 만들면 복사한다. 없으면 Gradle과 훅이 JDK 25를 찾지 못한다. |

## worktree에서

- Claude Code 세션이 도중에 worktree로 들어가도 `CLAUDE_PROJECT_DIR`은 처음 폴더 그대로다. 그래서 편집 훅은 고친 파일이 속한 체크아웃을 검사하고, Stop 훅은 이 저장소의 모든 체크아웃(메인 폴더와 worktree, `git worktree list`)에서 자기 세션의 표시 파일이 있는 곳마다 검사한다. 세션이 어느 폴더에서 끝내든 고친 체크아웃을 검사한다.
- Stop 훅은 끝내기마다 체크아웃 하나에서만 Gradle을 돌린다. 체크아웃마다 훅의 시간 제한(900초)을 온전히 쓰고, 뒤쪽 검사가 시간을 넘겨 앞쪽 실패까지 버려지는 일을 막기 위해서다. Gradle을 돌릴 체크아웃이 더 남으면 그 경로를 적어 끝내기를 막고, 다음 끝내기에서 검사한다.
- 끝내기 전 테스트는 파일을 고친 세션만 돌린다. 편집 훅이 이 저장소의 파일을 Edit/Write로 고치면, 그 파일이 속한 체크아웃의 Git 폴더(worktree는 `.git/worktrees/<이름>/`)에 `claude-test-pending-<세션 ID>` 표시 파일을 남긴다. Java가 아닌 파일(리소스, 마이그레이션, 빌드 설정)을 고쳐도 남긴다.
- Stop 훅은 자기 세션의 표시 파일이 있을 때만 커밋하지 않은 변경에서 테스트를 골라 돌린다. 통과하거나 검사할 변경이 없으면 표시를 지우고, 실패하면 남긴다. 체크아웃마다 직전 검사의 결과 하나를 기록하고(`build/tmp/claude-stop-hook.<세션 ID>.last`), 코드 상태(HEAD 트리와 커밋하지 않은 변경)가 그때와 같으면 다시 검사하지 않는다. 이미 통과한 상태면 표시만 지우고, 이미 실패한 상태면 다시 막지 않는다. 그래서 고칠 수 없는 실패(예: Docker 꺼짐)가 끝내기를 계속 막지는 않는다. 직전 결과만 남기므로 다른 상태를 거쳐 되돌아온 상태는 다시 검사한다.
- 같은 체크아웃에서 두 세션이 함께 작업하면 테스트가 서로의 미완성 변경을 본다. 작업마다 worktree를 따로 쓰면 피할 수 있다. 세션이 테스트를 통과하기 전에 닫히면 표시 파일이 남는다. 다른 세션은 읽지 않으므로 지워도 된다.
- 훅이 실행하는 스크립트와 Claude Code가 읽는 `settings.json`은 처음 폴더(보통 메인 폴더)의 것이다. worktree에서 바꾼 훅과 설정은 main에 머지되고 메인 폴더가 갱신된 뒤에 적용된다.
- 메인 폴더에서 연 세션의 셸 명령이 그 안의 worktree의 `.codex/`를 고치지 못하게 `sandbox.filesystem.denyWrite`에 `.claude/worktrees/*/.codex`를 뒀다. 이 패턴은 macOS에서만 동작한다.
- 쓰기 금지 때문에 `.codex/`의 파일을 만들거나 지우거나 바꾸는 Git 명령은 Claude Code의 샌드박스 안에서 실패한다. worktree 만들기와 지우기(`git worktree add`, `git worktree remove`), `.codex/`가 서로 다른 브랜치 사이의 전환과 병합이 그렇다. 이런 명령은 샌드박스 밖에서 실행한다.

## 받아들인 한계

2026-12-14에 설정을 점검하고 아래는 그대로 두기로 했다(사용자 결정).

- **훅은 샌드박스 밖에서 Gradle을 돌린다.** Claude가 고칠 수 있는 빌드 스크립트와 테스트가 샌드박스 밖에서 실행된다. 테스트가 Docker(Testcontainers)를 써서 Codex 프로필로 감싸 돌리기 어렵다.
- **`docker *`(프로젝트 설정)와 `gh *`(개인 설정)는 샌드박스 밖에서 돈다.** Docker는 어떤 폴더든 컨테이너에 붙일 수 있어 읽기 금지가 미치지 않는다. 실행 전 권한 확인(기본 모드는 사용자, auto 모드는 분류기)이 마지막 방어선이다.
- **Edit/Write를 쓰지 않은 세션의 변경은 훅이 테스트하지 않는다.** 셸 명령이나 사람이 손으로 고친 변경은, 그 세션이 편집 도구로 그 체크아웃의 파일을 한 번도 고치지 않았으면 Stop 훅이 검사하지 않는다. PR CI의 빌드와 테스트에서 다시 걸린다.
- **Claude Code의 읽기 금지 규칙은 세션 폴더 기준이다.** `./.env`처럼 상대 경로라 세션 폴더 맨 위의 파일만 막는다. 하위 폴더의 사본이나, 다른 폴더에서 시작한 세션의 셸 명령에는 미치지 않는다. 그래서 `.env` 사본을 하위 폴더에 두지 않는다.

## 규칙을 바꿀 때

1. 위 표의 같은 행에 있는 두 도구의 설정을 함께 고친다.
2. 적용됐는지 확인한다.
   - Claude Code: `/permissions`, `/sandbox`, `/hooks`. worktree에서 바꾼 설정은 그 worktree에서 연 세션으로 확인한다.
   - Codex: `codex doctor`(적용된 샌드박스 요약), `codex sandbox -P airbob-readonly -- <명령>`(모델 호출 없이 그 프로필로 명령 실행)
3. 훅을 바꿨으면 `scripts/ci/test_claude_hooks.py`(임시 저장소·worktree와 가짜 `gradlew`로 편집·Stop 시나리오 실행)를 돌리고, 바뀐 동작을 그 테스트에 더한다. CI의 `scope` 잡도 이 테스트를 돌린다.
