#!/bin/bash
# Stop: 이 저장소의 체크아웃(메인 폴더와 모든 worktree) 중 편집 훅이 이 세션의 테스트 표시 파일을 남긴
# 곳마다, 커밋하지 않은 변경이 있는 영역의 테스트 실행
# 세션이 어느 폴더에서 끝내든 고친 체크아웃을 검사
# 표시가 없는 세션(Edit/Write를 쓰지 않은 세션)은 다른 세션이나 셸 명령의 변경이 있어도 검사하지 않음
# 통과하거나 검사할 변경이 없으면 표시를 지우고, 실패하면 남겨 코드를 바꾼 뒤 다시 검사
# core/core-api는 바뀐 영역의 테스트 패키지만, 다른 모듈(clients/*, support/* 등)은 작아서 test 태스크 전체
# 바뀐 모듈은 spotlessCheck도 실행
# 편집 훅이 포매팅하지만 정적이 아닌 와일드카드 import 같은 lint는 이 검사만 보고
# 포매팅 설정(루트 build.gradle, 버전 카탈로그, config/formatter)이 바뀌면 모든 모듈에서 실행
# 실패하면 stdout에 decision "block" JSON을 내고 종료 코드 0
# 종료 코드 2는 stdout이 비고 stderr에 "No such file"이나 "can't open"이 들어 있으면 훅 스크립트가 없는
# 것으로 처리되어 막지 못함
# 직전 검사와 같은 코드 상태면 다시 검사하지 않음(체크아웃마다 직전 결과 하나만 기록)
# 고칠 수 없는 실패(예: Docker 꺼짐)가 끝내기를 영원히 막지 않게 함
# Gradle은 끝내기마다 체크아웃 하나에서만 실행
# 훅의 시간 제한을 체크아웃마다 온전히 쓰고, 뒤쪽 검사의 시간 초과로 앞쪽 실패를 잃지 않게 함
# 남은 체크아웃은 이유에 적어 막고 다음 끝내기에서 검사
input=$(cat)
session=$(jq -r '.session_id // empty' <<<"$input")
session=${session//[^A-Za-z0-9-]/}
if [ -z "$session" ]; then
  # 종료 코드 1은 막지 않는 오류
  # Claude Code가 보여 주고 끝내기는 허용
  echo "test-before-stop hook: cannot read session_id from the hook input (is jq installed?)" >&2
  exit 1
fi

app=core/core-api
sources=(core clients support storage tests)
format_config=(build.gradle gradle/libs.versions.toml config/formatter)

# 체크아웃 하나 검사(하위 셸에서 실행)
# 막아야 하면 이유를 stdout으로 출력
# Gradle을 실행했으면 결과와 관계없이 1 반환
# 세 번째 인자가 있으면 Gradle을 실행하지 않고 미룸
check_checkout() {
  local root=$1 marker=$2 defer=$3
  cd "$root" || return 0

  changed=$({ git diff --name-only HEAD -- "${sources[@]}"; git ls-files --others --exclude-standard -- "${sources[@]}"; } | grep '/src/' | sort -u)
  format_changed=$({ git diff --name-only HEAD -- "${format_config[@]}"; git ls-files --others --exclude-standard -- "${format_config[@]}"; } | sort -u)
  [ -z "$changed" ] && [ -z "$format_changed" ] && { rm -f "$marker"; return 0; }

  # 지문은 HEAD 트리, 추적 중인 파일의 diff, 추적하지 않는 파일의 경로·내용 해시
  # 기록은 "<지문> pass|fail"
  # HEAD 트리가 없으면 브랜치 전환·리베이스로 구현이 바뀌어도 커밋하지 않은 변경이 같을 때 이전 기록을 재사용
  state=build/tmp/claude-stop-hook.$session.last
  fingerprint=$({ git rev-parse 'HEAD^{tree}'; git diff HEAD -- "${sources[@]}" "${format_config[@]}"; git ls-files --others --exclude-standard -z -- "${sources[@]}" "${format_config[@]}" | xargs -0 shasum; } 2>/dev/null | shasum | cut -d' ' -f1)
  case "$(cat "$state" 2>/dev/null)" in
    "$fingerprint pass") rm -f "$marker"; return 0 ;;
    "$fingerprint fail") return 0 ;;
  esac

  # 바뀐 core-api 파일을 영역으로 매핑: 템플릿 구조의 도메인 패키지(core/domain/<x>,
  # core/api/controller/v1/<x>, core/support/<x>), 그 밖의 core/<x> 패키지, 그 밖의 최상위 패키지, 마이그레이션
  areas=$(echo "$changed" | sed -nE \
    -e "s#^$app/src/(main|test)/java/(kr/kro/airbob/core/(domain|support|api/controller/v1)/[^/]+)/.*#\\2#p" \
    -e "s#^$app/src/(main|test)/java/(kr/kro/airbob/core/[^/]+)/.*#\\2#p" \
    -e "s#^$app/src/(main|test)/java/(kr/kro/airbob/[^/]+)/.*#\\2#p" \
    -e "s#^$app/src/main/resources/db/migration/.*#kr/kro/airbob/migration#p" | sort -u)

  tasks=()
  for module_dir in $(echo "$changed" | sed -nE 's#^((clients|support|storage|tests)/[^/]+)/src/.*#\1#p' | sort -u); do
    [ -f "$module_dir/build.gradle" ] && tasks+=(":${module_dir//\//:}:test")
  done

  app_args=()
  for area in $areas; do
    [ -d "$app/src/test/java/$area" ] && app_args+=(--tests "$(echo "$area" | tr / .)*")
  done
  # core-api나 클라이언트 모듈(kr.kro.airbob.client..)의 운영 코드 변경은 계층·동결 의존·코드·이름 규칙을 깰 수 있음
  # core-api 테스트의 클래스패스에 들어가는 tests/* 모듈(tests/api-docs)의 main 코드도 같음
  # core-api 테스트 변경은 테스트 이름 규칙(TestNamingRulesTest)을 깰 수 있음
  # 모두 몇 초 걸리는 테스트
  if echo "$changed" | grep -qE "^($app/src/(main|test)|(clients|tests)/[^/]+/src/main)/java/"; then
    app_args+=(--tests "kr.kro.airbob.architecture*")
  fi
  # --tests는 바로 앞 태스크에 적용되므로 core-api의 필터 태스크를 맨 뒤에 둠
  [ ${#app_args[@]} -gt 0 ] && tasks+=(":core:core-api:test" "${app_args[@]}")

  checks=()
  if [ -n "$format_changed" ]; then
    # 프로젝트 경로 없이 부르면 Gradle이 spotlessCheck가 있는 모든 모듈에서 실행
    checks=(spotlessCheck)
  else
    for module_dir in $(echo "$changed" | sed -nE 's#^((core|clients|support|storage|tests)/[^/]+)/src/.*#\1#p' | sort -u); do
      [ -f "$module_dir/build.gradle" ] && checks+=(":${module_dir//\//:}:spotlessCheck")
    done
  fi
  tasks=("${checks[@]}" "${tasks[@]}")
  [ ${#tasks[@]} -eq 0 ] && { rm -f "$marker"; return 0; }

  if [ -n "$defer" ]; then
    echo "Not checked yet: $root (another checkout ran Gradle in this stop). Stop again to check it."
    return 0
  fi

  # 실행 전에 fail로 기록
  # 시간 초과로 끊겨도 같은 상태로 다시 막지 않음
  mkdir -p "$(dirname "$state")" && echo "$fingerprint fail" > "$state"

  # --continue로 spotlessCheck가 실패해도 테스트까지 실행해 한 번에 보고
  # 표준 입력은 아래 루프의 체크아웃 목록이라 닫음
  # Gradle이 읽으면 뒤쪽 체크아웃을 검사하지 못함
  if out=$(./gradlew --continue "${tasks[@]}" 2>&1 < /dev/null); then
    echo "$fingerprint pass" > "$state"
    rm -f "$marker"
    return 1
  fi
  echo "spotlessCheck or tests failed for the changed areas in $root (./gradlew --continue ${tasks[*]}):"
  echo "$out" | grep -vE '^Picked up JAVA_TOOL_OPTIONS|UP-TO-DATE$' | tail -60
  return 1
}

# 세션 작업 폴더(cwd)는 편집한 체크아웃과 다를 수 있으므로 이 저장소의 모든 체크아웃에서 표시 파일을 찾음
cd "${CLAUDE_PROJECT_DIR:?}" || exit 0
reasons=""
ran_gradle=""
while IFS= read -r root; do
  marker="$(git -C "$root" rev-parse --absolute-git-dir 2>/dev/null)/claude-test-pending-$session"
  [ -e "$marker" ] || continue
  reason=$(check_checkout "$root" "$marker" "$ran_gradle") || ran_gradle=1
  [ -n "$reason" ] && reasons+="$reason"$'\n\n'
done < <(git worktree list --porcelain 2>/dev/null | sed -n 's/^worktree //p')

[ -n "$reasons" ] && jq -n --arg reason "$reasons" '{decision: "block", reason: $reason}'
exit 0
