# Claude Code·Codex 설정 위치

이 저장소는 AI 코딩 도구 두 가지를 쓴다. Claude Code는 작업을 하고, Codex CLI는 push 전 리뷰([AI 리뷰 기록](ai-review-log.md))에만 쓴다. 두 도구는 설정 파일을 따로 읽으므로, 이 문서는 어떤 제한이 어느 파일에 있는지 적는다. 값은 각 파일이 기준이다.

Claude Code는 2.1.325 이상을 쓴다. 그 전 버전은 세션이 하위 폴더로 `cd`하면 상대 경로 deny·ask 규칙(`Read(./.env)`, `Edit(.codex/**)`)이 프로젝트를 덮지 못한다(공식 변경 기록 2.1.325). Codex 프로필의 `/**` 패턴은 macOS에서만 동작한다. Linux의 Codex 샌드박스는 루트(`/`)에서 시작하는 패턴을 거부해 명령을 실행하지 못한다.

## 규칙별 위치

| 규칙 | Claude Code (`.claude/`) | Codex (`.codex/config.toml`의 `airbob-readonly` 프로필) |
|---|---|---|
| `.env`, `.env.*`, `secrets/` 읽기 금지 | `settings.json`의 `permissions.deny`. 샌드박스 안의 명령에도 적용된다 | `/**` 기준이라 작업 폴더 밖의 파일도 막는다 |
| `~/.ssh`, `~/.aws` 읽기 금지 | `settings.json`의 `permissions.deny`(Read 도구)와 `sandbox.filesystem.denyRead`(샌드박스 안의 명령) | 같은 프로필 |
| 쓰기 범위 | 프로젝트 폴더(기본 허용)와 `sandbox.filesystem.allowWrite`의 `/tmp` | 쓰기 금지(`:read-only` 확장) |
| `.codex/`는 마음대로 고치지 못함 | `settings.json`의 `permissions.ask`(Edit·Write 도구는 사용자에게 물음. `Edit(.codex/**)`는 어느 깊이의 `.codex/`에도 맞아 메인 폴더 세션이 worktree의 `.codex/`를 고칠 때도 물음)와 `sandbox.filesystem.denyWrite`(샌드박스 안의 명령은 쓰지 못함) | 쓰기 금지 |
| 네트워크 | `settings.json`의 `sandbox.network.allowedDomains`(GitHub, Maven·Gradle 레지스트리) | 샌드박스에서 도는 로컬 명령만 막음. 웹 검색 같은 Codex 자체 도구는 따로 설정되어 막지 않음 |
| Codex 리뷰 명령 | `skills/pr-ai-review/SKILL.md` | - |

Codex 리뷰는 `codex exec -c default_permissions="airbob-readonly"`로 프로필을 고른다. `-s`(`--sandbox`) 옵션을 주면 Codex가 프로필 전체를 무시해 `.env`가 읽힌다. 프로필 파일이 없는 체크아웃에서는 `default_permissions requires a [permissions] table` 오류로 멈추고, 제한 없이 돌지는 않는다.

## 저장소 밖의 파일

사람마다 다르고 커밋하지 않는다.

| 파일 | 이 저장소와의 관계 |
|---|---|
| `.claude/settings.local.json` | 개인 설정. 샌드박스 안의 Gradle이 쓰는 별도 홈(`GRADLE_USER_HOME`)과, 샌드박스 밖에서 도는 `gh *`를 여기에 둔다. |
| `~/.codex/config.toml` | 이 저장소가 신뢰(`trust_level = "trusted"`)로 등록돼 있어야 `.codex/config.toml`이 읽힌다. 전역 값이 `sandbox_mode = "danger-full-access"`, `approval_policy = "never"`라서, 이 저장소에서 Codex의 제한은 `.codex/config.toml`의 프로필뿐이다. |
| 루트 `gradle.properties` | 로컬 JDK 경로(`org.gradle.java.installations.paths`). `git worktree add`가 가져오지 않으므로 worktree를 만들면 복사한다. 없으면 Gradle이 JDK 25를 찾지 못한다. |

## worktree에서

- 같은 체크아웃에서 두 세션이 함께 작업하면 컴파일과 테스트가 서로의 미완성 변경을 본다. 작업마다 worktree를 따로 쓰면 피할 수 있다.
- Claude Code가 읽는 `settings.json`은 세션을 시작한 폴더(보통 메인 폴더)의 것이다. 세션이 도중에 worktree로 들어가도 바뀌지 않는다. worktree에서 바꾼 설정은 main에 머지되고 메인 폴더가 갱신된 뒤에 적용된다.
- 메인 폴더에서 연 세션의 셸 명령이 그 안의 worktree의 `.codex/`를 고치지 못하게 `sandbox.filesystem.denyWrite`에 `.claude/worktrees/*/.codex`를 뒀다. 이 패턴은 macOS에서만 동작한다.
- 쓰기 금지 때문에 `.codex/`의 파일을 만들거나 지우거나 바꾸는 Git 명령은 Claude Code의 샌드박스 안에서 실패한다. worktree 만들기와 지우기(`git worktree add`, `git worktree remove`), `.codex/`가 서로 다른 브랜치 사이의 전환과 병합이 그렇다. 이런 명령은 샌드박스 밖에서 실행한다.

## 받아들인 한계

2026-12-14에 설정을 점검하며 그대로 두기로 한 것과 그 뒤에 정한 것이다(사용자 결정).

- **`docker *`(프로젝트 설정)와 `gh *`(개인 설정)는 샌드박스 밖에서 돈다.** Docker는 어떤 폴더든 컨테이너에 붙일 수 있어 읽기 금지가 미치지 않는다. 실행 전 권한 확인(기본 모드는 사용자, auto 모드는 분류기)이 마지막 방어선이다.
- **push 전 전체 빌드는 샌드박스 밖에서 돈다.** 테스트가 Docker(Testcontainers)를 쓰는데 샌드박스 안에서는 Docker 소켓에 닿지 못한다. 그래서 Claude가 고칠 수 있는 빌드 스크립트와 테스트가 샌드박스 밖에서 실행된다. 마지막 방어선은 위와 같은 실행 전 권한 확인이다.
- **로컬 검사를 훅으로 강제하지 않는다.** 포매팅, 컴파일, 테스트는 push 전 `./gradlew spotlessApply`와 `./gradlew build`(`CLAUDE.md`의 규칙), 그리고 PR CI에서 확인한다. 전에 쓰던 두 훅은 2026-12-15에 뺐다(사용자 결정). 수치는 2026-11-20부터의 세션 기록에서 셌다.
  - 끝내기 전에 바뀐 영역을 테스트하던 Stop 훅은 하위 에이전트나 백그라운드 빌드와 같은 체크아웃에서 겹치면 거짓으로 실패했다. 끝내기를 막은 13번 가운데 실제 문제를 잡은 것은 4번이었다.
  - 편집마다 포매팅하고 컴파일하던 편집 훅은 Java 편집 652번 중 219번 실패했는데, 바로 다음 동작에서 오류 난 파일을 고친 것은 51번이었다. 표본 24번은 대부분 여러 파일을 고치는 중간 상태였다. 편집 한 번에 중앙값 12초가 걸렸고, 쓰는 코드보다 먼저 넣은 import를 지웠다.
- **Claude Code의 읽기 금지 규칙은 세션 폴더 기준이다.** `./.env`처럼 상대 경로라 세션 폴더 맨 위의 파일만 막는다. 하위 폴더의 사본이나, 다른 폴더에서 시작한 세션의 셸 명령에는 미치지 않는다. 그래서 `.env` 사본을 하위 폴더에 두지 않는다.

## 규칙을 바꿀 때

1. 위 표의 같은 행에 있는 두 도구의 설정을 함께 고친다.
2. 적용됐는지 확인한다.
   - Claude Code: `/permissions`, `/sandbox`. worktree에서 바꾼 설정은 그 worktree에서 연 세션으로 확인한다.
   - Codex: `codex doctor`(적용된 샌드박스 요약), `codex sandbox -P airbob-readonly -- <명령>`(모델 호출 없이 그 프로필로 명령 실행)
