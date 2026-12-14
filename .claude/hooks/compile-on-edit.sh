#!/bin/bash
# PostToolUse(Edit|Write): 편집한 Java 파일을 Spotless(네이버 컨벤션)로 포매팅한 뒤 그 파일이 속한
# Gradle 모듈의 소스셋 컴파일
# Gradle 한 번 실행으로 둘 다 처리
# 모듈 위치는 <그룹>/<모듈>/(core/core-api, clients/*, support/* 등)
# 포매팅이나 컴파일이 실패하면 Gradle 출력을 stderr로 내고 종료 코드 2
# Spotless의 IDE 훅 모드는 lint(정적이 아닌 와일드카드 import)를 건너뜀
# lint는 Stop 훅의 spotlessCheck가 보고
# 이 저장소의 파일이면 종류와 관계없이 세션별 테스트 표시 파일을 남김
# Stop 훅은 표시가 있는 세션만 테스트

input=$(cat)
session=$(jq -r '.session_id // empty' <<<"$input")
session=${session//[^A-Za-z0-9-]/}
if [ -z "$session" ]; then
  echo "compile-on-edit hook: cannot read session_id from the hook input (is jq installed?)" >&2
  exit 2
fi
file=$(jq -r '.tool_input.file_path // empty' <<<"$input")
[ -n "$file" ] || exit 0

# 검사 위치는 편집한 파일이 속한 체크아웃(워크트리 포함), 이 저장소(같은 Git 공용 폴더)일 때만
# 세션이 워크트리에 들어가도 CLAUDE_PROJECT_DIR는 세션을 시작한 폴더 그대로
common_dir() { git -C "$1" rev-parse --path-format=absolute --git-common-dir 2>/dev/null; }
# git이 돌려주는 체크아웃 경로는 심볼릭 링크를 푼 실제 경로라 파일 경로도 실제 경로로 맞춤(예: /tmp → /private/tmp)
dir=$(cd "$(dirname "$file")" 2>/dev/null && pwd -P) || exit 0
root=$(git -C "$dir" rev-parse --show-toplevel 2>/dev/null) || exit 0
[ "$(common_dir "$root")" = "$(common_dir "${CLAUDE_PROJECT_DIR:?}")" ] || exit 0

# 체크아웃마다 따로인 Git 폴더(worktree는 .git/worktrees/<이름>)에 표시
# 리소스·마이그레이션·빌드 설정만 고쳐도 Stop 훅의 검사 대상이므로 아래 Java 파일 필터보다 앞에서 남김
touch "$(git -C "$root" rev-parse --absolute-git-dir)/claude-test-pending-$session" || exit 2

file="$dir/${file##*/}"
relative=${file#"$root"/}

[[ "$relative" =~ ^([a-z0-9-]+)/([a-z0-9-]+)/src/(main|test)/java/.+\.java$ ]] || exit 0
module_dir="${BASH_REMATCH[1]}/${BASH_REMATCH[2]}"
module=":${BASH_REMATCH[1]}:${BASH_REMATCH[2]}"
if [ "${BASH_REMATCH[3]}" = main ]; then task="$module:compileJava"; else task="$module:compileTestJava"; fi
[ -f "$root/$module_dir/build.gradle" ] || exit 0

cd "$root" || exit 0
if ! out=$(./gradlew -q spotlessApply -PspotlessIdeHook="$file" "$task" 2>&1); then
  {
    echo "spotlessApply or $task failed after editing $relative:"
    echo "$out" | grep -v '^Picked up JAVA_TOOL_OPTIONS' | tail -40
  } >&2
  exit 2
fi
