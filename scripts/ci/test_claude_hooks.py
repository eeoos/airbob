"""Claude Code 훅(.claude/hooks)의 표시 파일, 체크아웃 순회, 검사 기록 확인

임시 Git 저장소와 worktree에서 훅을 실행하고, gradlew는 호출 위치만 기록하는 가짜로 바꿈
"""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

HOOKS = Path(__file__).resolve().parents[2] / '.claude' / 'hooks'
SOURCE = 'core/core-api/src/main/java/kr/kro/airbob/core/domain/x/A.java'
TEST = 'core/core-api/src/test/java/kr/kro/airbob/core/domain/x/ATest.java'
# 편집 훅의 포매팅·컴파일(spotlessApply)은 항상 성공
# Stop 훅의 검사는 표준 입력을 모두 읽고 호출 위치를 기록
# 훅이 입력을 닫지 않으면 체크아웃 목록이 소비되어 두 체크아웃 테스트가 실패
# 체크아웃 루트의 gradle-exit 파일이 종료 코드(없으면 0)
FAKE_GRADLEW = ('#!/bin/bash\n[ "$2" = spotlessApply ] && exit 0\ncat > /dev/null\necho "$PWD" >> "$GRADLE_LOG"\n'
                'exit "$(cat gradle-exit 2>/dev/null || echo 0)"\n')


class HookTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        base = Path(directory.name).resolve()
        self.log = base / 'gradle.log'
        self.main = base / 'main'
        self.main.mkdir()
        self.git(self.main, 'init', '-q')
        self.git(self.main, 'config', 'user.name', 'CI test')
        self.git(self.main, 'config', 'user.email', 'ci@example.invalid')
        self.write(self.main, SOURCE, 'class A { int v() { return 1; } }\n')
        self.write(self.main, TEST, 'class ATest {}\n')
        self.write(self.main, 'core/core-api/build.gradle', '')
        self.write(self.main, '.gitignore', 'build/\ngradle-exit\n')
        self.write(self.main, 'gradlew', FAKE_GRADLEW)
        (self.main / 'gradlew').chmod(0o755)
        self.git(self.main, 'add', '-A')
        self.git(self.main, 'commit', '-q', '-m', 'base')
        self.worktree = base / 'worktree'
        self.git(self.main, 'worktree', 'add', '-q', '-b', 'work', str(self.worktree))

    def git(self, root, *args):
        return subprocess.check_output(['git', '-C', str(root), *args], stderr=subprocess.PIPE).decode().strip()

    def write(self, root, path, text):
        (root / path).parent.mkdir(parents=True, exist_ok=True)
        (root / path).write_text(text)

    def marker(self, root, session='s1'):
        return Path(self.git(root, 'rev-parse', '--absolute-git-dir')) / f'claude-test-pending-{session}'

    def edit(self, root, path, text, session='s1'):
        self.write(root, path, text)
        result = self.run_hook('compile-on-edit.sh', {'session_id': session, 'tool_input': {'file_path': str(root / path)}})
        self.assertEqual(result.returncode, 0, result.stderr)

    def stop(self, session='s1'):
        """Stop 훅 실행

        막으면 이유, 아니면 None과 이번에 Gradle을 실행한 체크아웃 목록 반환
        """
        self.log.write_text('')
        result = self.run_hook('test-before-stop.sh', {'session_id': session})
        self.assertEqual(result.returncode, 0, result.stderr)
        reason = None
        if result.stdout.strip():
            decision = json.loads(result.stdout)
            self.assertEqual(decision['decision'], 'block')
            reason = decision['reason']
        return reason, [Path(line) for line in self.log.read_text().splitlines()]

    def run_hook(self, name, payload):
        environment = dict(os.environ, CLAUDE_PROJECT_DIR=str(self.main), GRADLE_LOG=str(self.log))
        return subprocess.run(['bash', str(HOOKS / name)], input=json.dumps(payload), capture_output=True, text=True,
                              env=environment, cwd=self.main)

    def test_an_edit_in_a_worktree_is_checked_even_when_the_session_stops_in_the_main_folder(self):
        self.write(self.worktree, 'gradle-exit', '1')
        self.edit(self.worktree, SOURCE, 'class A { int v() { return 2; } }\n')
        self.assertTrue(self.marker(self.worktree).exists())
        self.assertFalse(self.marker(self.main).exists())

        reason, ran = self.stop()
        self.assertIn(f'tests failed for the changed areas in {self.worktree}', reason)
        self.assertEqual(ran, [self.worktree])

    def test_a_session_without_a_marker_ignores_the_changes_of_another_session(self):
        self.write(self.main, 'gradle-exit', '1')
        self.edit(self.main, SOURCE, 'class A { int v() { return 2; } }\n', session='s1')
        self.assertEqual(self.stop(session='s2'), (None, []))
        self.assertIsNotNone(self.stop(session='s1')[0])

    def test_a_pass_removes_the_marker_and_the_same_state_is_not_checked_again(self):
        self.edit(self.main, SOURCE, 'class A { int v() { return 2; } }\n')
        self.assertEqual(self.stop(), (None, [self.main]))
        self.assertFalse(self.marker(self.main).exists())

        self.edit(self.main, 'README.md', 'docs\n')
        self.assertEqual(self.stop(), (None, []))
        self.assertFalse(self.marker(self.main).exists())

    def test_a_failure_blocks_once_and_keeps_the_marker(self):
        self.write(self.main, 'gradle-exit', '1')
        self.edit(self.main, SOURCE, 'class A { int v() { return 2; } }\n')
        self.assertIsNotNone(self.stop()[0])
        self.assertEqual(self.stop(), (None, []))
        self.assertTrue(self.marker(self.main).exists())

    def test_each_new_state_of_a_tracked_file_is_checked_and_only_the_last_result_is_kept(self):
        self.write(self.main, 'gradle-exit', '1')
        for value in (2, 3, 2):
            self.edit(self.main, SOURCE, f'class A {{ int v() {{ return {value}; }} }}\n')
            self.assertEqual(self.stop()[1], [self.main], f'return {value}')
        self.assertEqual(self.stop(), (None, []))

    def test_without_changes_to_check_the_marker_is_removed(self):
        self.edit(self.main, 'README.md', 'docs\n')
        self.assertEqual(self.stop(), (None, []))
        self.assertFalse(self.marker(self.main).exists())

    def test_renaming_an_untracked_file_is_checked_again(self):
        self.write(self.main, 'gradle-exit', '1')
        self.edit(self.main, 'core/core-api/src/test/java/kr/kro/airbob/core/domain/x/BTest.java', 'class BTest {}\n')
        self.assertIsNotNone(self.stop()[0])
        test_dir = self.main / 'core/core-api/src/test/java/kr/kro/airbob/core/domain/x'
        (test_dir / 'BTest.java').rename(test_dir / 'CTest.java')
        self.edit(self.main, 'README.md', 'docs\n')
        self.assertEqual(self.stop()[1], [self.main])

    def test_a_new_head_with_the_same_uncommitted_change_is_checked_again(self):
        self.git(self.main, 'checkout', '-q', '-b', 'other')
        self.write(self.main, SOURCE, 'class A { int v() { return 3; } }\n')
        self.git(self.main, 'commit', '-q', '-am', 'other')
        self.git(self.main, 'checkout', '-q', '-')
        self.edit(self.main, TEST, 'class ATest { int t; }\n')
        self.assertEqual(self.stop(), (None, [self.main]))

        self.write(self.main, TEST, 'class ATest {}\n')
        self.git(self.main, 'checkout', '-q', 'other')
        self.edit(self.main, TEST, 'class ATest { int t; }\n')
        self.assertEqual(self.stop()[1], [self.main])

    def test_gradle_runs_in_one_checkout_per_stop_and_the_rest_waits_for_the_next_stop(self):
        for root in (self.main, self.worktree):
            self.write(root, 'gradle-exit', '1')
            self.edit(root, SOURCE, 'class A { int v() { return 2; } }\n')

        reason, ran = self.stop()
        self.assertEqual(ran, [self.main])
        self.assertIn(f'tests failed for the changed areas in {self.main}', reason)
        self.assertIn(f'Not checked yet: {self.worktree}', reason)

        reason, ran = self.stop()
        self.assertEqual(ran, [self.worktree])
        self.assertIn(f'tests failed for the changed areas in {self.worktree}', reason)
        self.assertNotIn(str(self.main), reason)

        self.assertEqual(self.stop(), (None, []))

    def test_a_pass_in_one_checkout_still_blocks_until_the_other_is_checked(self):
        for root in (self.main, self.worktree):
            self.edit(root, SOURCE, 'class A { int v() { return 2; } }\n')

        reason, ran = self.stop()
        self.assertEqual(ran, [self.main])
        self.assertIn(f'Not checked yet: {self.worktree}', reason)
        self.assertEqual(self.stop(), (None, [self.worktree]))


if __name__ == '__main__':
    unittest.main()
