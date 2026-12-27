import contextlib
import io
import json
from pathlib import Path
import re
import tempfile
from types import SimpleNamespace
import unittest
from unittest import mock

import claude_review
import pr_report
from test_contracts import TempRepo

RULE = '---\npaths:\n  - "scripts/**/*"\n---\n\n# CI rule\n'
OTHER_RULE = '---\npaths:\n  - "core/**/*"\n---\n\n# Core rule\n'
# 상수의 오타로 테스트가 실패하도록 모듈 상수가 아닌 실제 경로
CONVENTION = 'docs/development/coding-convention.md'


def message(text='{"summary": "지적 없음"}', stop_reason='end_turn', **usage):
    counts = dict(input_tokens=1000, output_tokens=200, cache_creation_input_tokens=None, cache_read_input_tokens=None)
    counts.update(usage)
    return SimpleNamespace(stop_reason=stop_reason, stop_details=None, model='claude-opus-5-5',
                           content=[SimpleNamespace(type='thinking'), SimpleNamespace(type='text', text=text)],
                           usage=SimpleNamespace(**counts))


class RequestTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.repo = TempRepo(directory.name)
        self.repo.write(claude_review.GUIDE, '# 리뷰 기준\n')
        self.repo.write('CLAUDE.md', '# Project\n')
        self.repo.write('.claude/rules/ci.md', RULE)
        self.repo.write('.claude/rules/core.md', OTHER_RULE)
        self.repo.write('scripts/old.py', 'old\n')
        self.repo.write('scripts/kept.py', 'a = 1\n')
        self.base = self.repo.commit('base')
        self.reader = pr_report.Repo(directory.name)

    def test_the_request_holds_the_criteria_matching_rules_and_changed_files(self):
        self.repo.write('scripts/kept.py', 'a = 2\nfence = "```"\n')
        (self.repo.root / 'scripts/old.py').unlink()
        head = self.repo.commit('change scripts')

        system, text, omitted = claude_review.build_request(self.reader, self.base, head, 'PR 제목', 'PR 설명',
                                                            criteria=self.base)

        # 신뢰하는 기준과 규칙은 시스템 프롬프트에, PR은 사용자 메시지에만 있는지 확인
        self.assertTrue(system.startswith(claude_review.SYSTEM))
        self.assertIn('# 리뷰 기준 (docs/development/code-review.md)\n\n# 리뷰 기준', system)
        self.assertIn('# 프로젝트 규칙 (CLAUDE.md)', system)
        self.assertIn('(.claude/rules/ci.md)', system)
        self.assertNotIn('core.md', system)
        self.assertNotIn('# 리뷰 기준', text)
        self.assertNotIn('PR 설명', system)
        self.assertIn('제목: PR 제목\n\nPR 설명', text)
        self.assertIn('change scripts', text)
        self.assertIn('-a = 1\n+a = 2', text)
        # 바뀐 파일은 담긴 어떤 펜스보다 긴 펜스로 전체를 보내고 삭제한 파일은 보내지 않음
        self.assertIn('## scripts/kept.py\n\n````\na = 2\nfence = "```"\n````', text)
        self.assertNotIn('## scripts/old.py', text)
        self.assertEqual(omitted, [])

    def test_large_or_binary_files_are_left_to_the_diff(self):
        self.repo.write('scripts/big.py', 'x' * (claude_review.FILE_LIMIT + 1))
        (self.repo.root / 'scripts/data.bin').write_bytes(b'\xff\xfe\x00binary')
        # UTF-16으로 쓴 ASCII는 UTF-8로 디코딩되지만 NUL 바이트를 담아 NUL 검사만 잡아냄
        (self.repo.root / 'scripts/utf16.txt').write_bytes('AB'.encode('utf-16-le'))
        head = self.repo.commit('add files')

        _, text, omitted = claude_review.build_request(self.reader, self.base, head, criteria=self.base)

        self.assertEqual(sorted(omitted), ['scripts/big.py', 'scripts/data.bin', 'scripts/utf16.txt'])
        self.assertIn('전체 내용을 싣지 않은 파일(크기 한도 또는 바이너리, diff만 있음): ', text)
        self.assertIn('제목: (없음)\n\n(설명 없음)', text)

    def test_the_convention_is_sent_only_when_the_change_touches_it_or_what_enforces_it(self):
        heading = f'코딩 컨벤션 ({CONVENTION})\n\n# 코딩 컨벤션\n\n커밋 제목은 type으로 시작한다'
        self.repo.write(CONVENTION, '# 코딩 컨벤션\n\n커밋 제목은 type으로 시작한다\n')
        base = self.repo.commit('add the convention')

        self.repo.write('scripts/ci/commit_messages.py', 'TYPES = ()\n')
        checker = self.repo.commit('change only the commit checker')
        system, _, _ = claude_review.build_request(self.reader, base, checker, criteria=base)
        self.assertIn(heading, system)

        self.repo.write(CONVENTION, '# 코딩 컨벤션\n\n커밋 제목은 자유롭게 쓴다\n')
        rule = self.repo.commit('change only the rule')
        system, text, _ = claude_review.build_request(self.reader, checker, rule, criteria=base)
        # 규칙 원문은 기준 커밋에서 읽고 PR이 고친 원문은 리뷰할 자료일 뿐
        self.assertIn(heading, system)
        self.assertNotIn('자유롭게', system)
        self.assertIn('+커밋 제목은 자유롭게 쓴다', text)

        self.repo.write('scripts/kept.py', 'a = 3\n')
        feature = self.repo.commit('change a feature script')
        system, _, _ = claude_review.build_request(self.reader, rule, feature, criteria=base)
        self.assertNotIn(CONVENTION, system)

    def test_the_paths_that_enforce_or_copy_the_convention(self):
        for path, sent in (('build.gradle', True), ('config/formatter/naver-eclipse-formatter.xml', True),
                           ('.claude/rules/java-conventions.md', True),
                           ('core/core-api/src/test/java/kr/kro/airbob/architecture/CodingRulesTest.java', True),
                           ('core/core-api/src/test/java/kr/kro/airbob/testsupport/'
                            'SharedContainersCleanupExtensionTest.java', True),
                           ('core/core-api/src/test/java/kr/kro/airbob/testsupport/SharedContainers.java', False),
                           ('scripts/ci/test_commit_messages.py', True), ('core/core-api/build.gradle', False),
                           ('gradle/libs.versions.toml', False)):
            with self.subTest(path):
                self.assertEqual(claude_review.touches_convention([path]), sent)

    def test_criteria_and_rules_come_from_the_criteria_commit(self):
        # PR head도, PR이 쌓인 base 브랜치도 PR이 리뷰받는 기준을 약하게 만들 수 없음
        self.repo.write(CONVENTION, '# 원래 규칙\n')
        criteria = self.repo.commit('the default branch with the convention')
        self.repo.write(claude_review.GUIDE, '# 약해진 기준\n')
        self.repo.write('.claude/rules/ci.md', '---\npaths:\n  - "nothing/**"\n---\n')
        self.repo.write(CONVENTION, '# base에서 약해진 규칙\n')
        stacked_base = self.repo.commit('a base branch that weakens the rules')
        self.repo.write('scripts/kept.py', 'a = 2\n')
        self.repo.write('scripts/ci/commit_messages.py', 'TYPES = ()\n')
        self.repo.write('CLAUDE.md', '# Weakened\n')
        self.repo.write(CONVENTION, '# head에서 약해진 규칙\n')
        head = self.repo.commit('weaken more and change a script and the checker')

        system, _, _ = claude_review.build_request(self.reader, stacked_base, head, criteria=criteria)

        self.assertIn('# 리뷰 기준 (docs/development/code-review.md)\n\n# 리뷰 기준\n', system)
        self.assertIn('# 프로젝트 규칙 (CLAUDE.md)\n\n# Project\n', system)
        self.assertIn('(.claude/rules/ci.md)\n\n' + RULE, system)
        self.assertIn(f'({CONVENTION})\n\n# 원래 규칙', system)
        self.assertNotIn('약해진 규칙', system)

    def test_criteria_the_pr_adds_are_not_used(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        repo = TempRepo(directory.name)
        repo.write('scripts/a.py', 'a\n')
        main = repo.commit('main without criteria')
        repo.write(claude_review.GUIDE, '# 새 기준\n')
        head = repo.commit('add the guide')

        system, _, _ = claude_review.build_request(pr_report.Repo(directory.name), main, head, criteria=main)

        self.assertIn('# 리뷰 기준 (docs/development/code-review.md)\n\n(없음)', system)
        self.assertIn('# 프로젝트 규칙 (CLAUDE.md)\n\n(없음)', system)

    def test_a_change_beyond_the_diff_limit_is_not_reviewed(self):
        self.repo.write('scripts/big.py', 'x\n' * claude_review.DIFF_LIMIT)
        head = self.repo.commit('huge')
        with self.assertRaises(claude_review.ReviewSkipped):
            claude_review.build_request(self.reader, self.base, head, criteria=self.base)

    def test_changed_files_beyond_the_request_budget_are_left_to_the_diff(self):
        self.repo.write('scripts/kept.py', 'b = 2\n' * 1000)
        head = self.repo.commit('long file')
        system, text, omitted = claude_review.build_request(self.reader, self.base, head, criteria=self.base)
        self.assertEqual(omitted, [])

        # 예산이 작으면 파일은 diff로만 남기되 한도 안에서 변경은 리뷰
        limit = len(system) + len(text) - 3000
        with mock.patch.object(claude_review, 'REQUEST_LIMIT', limit):
            system, text, omitted = claude_review.build_request(self.reader, self.base, head, criteria=self.base)
        self.assertEqual(omitted, ['scripts/kept.py'])
        self.assertLessEqual(len(system) + len(text), limit)
        self.assertIn('+b = 2', text)

    def test_deleted_files_take_no_room_in_the_budget(self):
        # 삭제한 경로는 보내지도 나열하지도 않으므로 그런 경로가 많아도 한도에 맞는 요청을 밀어내면 안 됨
        for index in range(300):
            self.repo.write(f'scripts/deleted/{"long-name-" * 5}{index}.py', '')
        base = self.repo.commit('many empty files')
        for index in range(300):
            (self.repo.root / f'scripts/deleted/{"long-name-" * 5}{index}.py').unlink()
        head = self.repo.commit('delete them')
        system, text, _ = claude_review.build_request(self.reader, base, head, criteria=base)

        # 예비분은 정확: 한도에 글자 하나까지 맞는 요청은 리뷰하고 하나 더 많으면 생략
        size = len(system) + len(text)
        with mock.patch.object(claude_review, 'REQUEST_LIMIT', size):
            self.assertEqual(claude_review.build_request(self.reader, base, head, criteria=base)[1], text)
        with mock.patch.object(claude_review, 'REQUEST_LIMIT', size - 1), self.assertRaises(claude_review.ReviewSkipped):
            claude_review.build_request(self.reader, base, head, criteria=base)

    def test_a_request_beyond_the_total_limit_is_not_sent(self):
        self.repo.write('scripts/kept.py', 'a = 2\n')
        head = self.repo.commit('small change')
        with mock.patch.object(claude_review, 'REQUEST_LIMIT', 100), self.assertRaises(claude_review.ReviewSkipped):
            claude_review.build_request(self.reader, self.base, head, criteria=self.base)


class ResponseTests(unittest.TestCase):
    def test_the_summary_comes_from_the_structured_output(self):
        self.assertEqual(claude_review.summary_of(message('{"summary": "  | 파일 | 심각도 |  "}')), '| 파일 | 심각도 |')

    def test_an_answer_continued_by_a_fallback_model_is_joined(self):
        continued = message('{"summary": "앞부분')
        continued.content += [SimpleNamespace(type='fallback'), SimpleNamespace(type='text', text=' 뒷부분"}')]
        self.assertEqual(claude_review.summary_of(continued), '앞부분 뒷부분')

    def test_a_response_without_a_summary_fails_the_run(self):
        for bad in (message(stop_reason='refusal'), message(stop_reason='max_tokens'),
                    message('{"summary": ""}'), SimpleNamespace(stop_reason='end_turn', content=[])):
            with self.assertRaises(RuntimeError):
                claude_review.summary_of(bad)

    def test_one_request_with_structured_output_effort_and_fallback(self):
        calls = []

        class Stream:
            def __enter__(self):
                return self

            def __exit__(self, *exc):
                return False

            def get_final_message(self):
                return message()

        def stream(**kwargs):
            calls.append(kwargs)
            return Stream()

        client = SimpleNamespace(beta=SimpleNamespace(messages=SimpleNamespace(stream=stream)))
        response = claude_review.review('지시와 기준', '변경 내용', client)

        self.assertEqual(claude_review.summary_of(response), '지적 없음')
        self.assertEqual(len(calls), 1)
        request = calls[0]
        self.assertEqual((request['model'], request['fallbacks']), ('claude-opus-5-5', 'default'))
        self.assertEqual(request['output_config']['effort'], 'xhigh')
        self.assertEqual(request['max_tokens'], 128000)
        self.assertEqual(request['output_config']['format']['schema']['required'], ['summary'])
        self.assertEqual(request['system'], '지시와 기준')
        self.assertEqual(request['messages'], [{'role': 'user', 'content': '변경 내용'}])
        self.assertNotIn('tools', request)

    def test_cost_uses_the_list_prices(self):
        usage = message(input_tokens=100_000, output_tokens=10_000, cache_read_input_tokens=50_000).usage
        # 백만 토큰당 100,000 × $4 + 10,000 × $20 + 50,000 × $0.2
        self.assertEqual(claude_review.usage_details(usage),
                         '토큰: claude-opus-5-5 입력 100,000 / 출력 10,000 · 추정 비용 $0.61')

    def test_every_attempt_of_a_fallback_is_shown_and_not_priced(self):
        attempt = dict(cache_creation_input_tokens=0, cache_read_input_tokens=0)
        usage = message(input_tokens=2000, output_tokens=300).usage
        usage.iterations = [
            SimpleNamespace(type='message', model='claude-opus-5-5', input_tokens=1000, output_tokens=100, **attempt),
            SimpleNamespace(type='fallback_message', model='claude-opus-4-8', input_tokens=2000, output_tokens=300,
                            **attempt)]
        self.assertEqual(claude_review.usage_details(usage),
                         '토큰: claude-opus-5-5 입력 1,000 / 출력 100, claude-opus-4-8 입력 2,000 / 출력 300'
                         ' · 대체 모델이 실행돼 비용은 Console에서 확인')


class SubscriptionTests(unittest.TestCase):
    RESULT = {'is_error': False, 'duration_ms': 274207, 'stop_reason': 'tool_use', 'result': '원문',
              'structured_output': {'summary': '지적 없음'},
              'modelUsage': {'claude-opus-5-5': {'inputTokens': 1000, 'outputTokens': 200}}}

    def run_claude(self, returncode=0, auth='claude.ai', **changes):
        self.calls, self.log = [], io.StringIO()

        def run(command, **kwargs):
            if command[1:3] == ['auth', 'status']:
                return SimpleNamespace(returncode=0, stdout=json.dumps({'authMethod': auth}), stderr='')
            prompt = Path(command[command.index('--system-prompt-file') + 1]).read_text()
            self.calls.append((command, kwargs, prompt))
            return SimpleNamespace(returncode=returncode, stdout=json.dumps({**self.RESULT, **changes}), stderr='')
        with mock.patch.object(claude_review.subprocess, 'run', side_effect=run), contextlib.redirect_stdout(self.log):
            return claude_review.review_on_subscription('지시', '요청')

    def test_one_claude_run_with_the_same_settings_and_nothing_local(self):
        environ = dict(PATH='/bin', CLAUDE_CODE_EFFORT_LEVEL='low', GITHUB_TOKEN='github')
        with mock.patch.dict('os.environ', environ, clear=True):
            self.run_claude()
        [(command, kwargs, prompt)] = self.calls
        option = lambda name: command[command.index(name) + 1]
        self.assertEqual(command[:2], ['claude', '-p'])
        self.assertEqual((option('--model'), option('--effort')), (claude_review.MODEL, claude_review.EFFORT))
        self.assertEqual(json.loads(option('--json-schema')), claude_review.SCHEMA)
        self.assertEqual((option('--tools'), option('--setting-sources')), ('', ''))
        self.assertIn('--strict-mcp-config', command)
        # 구독 로그인을 읽지 않는 옵션
        self.assertNotIn('--bare', command)
        self.assertEqual((prompt, kwargs['input']), ('지시', '요청'))
        self.assertNotEqual(Path(kwargs['cwd']).resolve(), Path.cwd().resolve())
        # --effort보다 먼저 쓰이는 값과 GitHub 토큰은 넘기지 않음
        self.assertEqual(kwargs['env'], dict(PATH='/bin', DISABLE_PROMPT_CACHING='1',
                                             CLAUDE_CODE_MAX_OUTPUT_TOKENS=str(claude_review.MAX_TOKENS)))

    def test_nothing_is_sent_unless_claude_uses_the_subscription_login(self):
        # 2026-12-27에 claude auth status로 확인한 값: API 키, 클라우드 공급자, 페더레이션·토큰, 로그인 안 함
        for auth in ('api_key', 'third_party', 'oauth_token', 'none'):
            with self.subTest(auth), self.assertRaisesRegex(RuntimeError, f'subscription login.*{auth}'):
                self.run_claude(auth=auth)
            self.assertEqual(self.calls, [])

    def test_the_result_reads_like_an_api_response_without_a_price(self):
        response = self.run_claude()
        self.assertEqual(claude_review.summary_of(response), '지적 없음')
        self.assertEqual(claude_review.usage_details(response.usage, subscription=True),
                         '토큰: claude-opus-5-5 입력 1,000 / 출력 200 · 구독 한도 사용')

    def test_a_failed_run_or_an_empty_review_is_not_a_review(self):
        for changes in (dict(returncode=1), dict(is_error=True)):
            with self.subTest(changes), self.assertRaisesRegex(RuntimeError, 'claude -p failed.*원문'):
                self.run_claude(**changes)
        with self.assertRaisesRegex(RuntimeError, 'empty summary'):
            claude_review.summary_of(self.run_claude(structured_output={'summary': ' '}))

    def test_a_response_without_structured_output_keeps_its_usage_and_text_but_is_not_a_review(self):
        # 원문이 같은 모양의 JSON이어도 구조화 출력이 없으면 리뷰가 아님
        response = self.run_claude(structured_output=None, stop_reason='end_turn', result='{"summary": "미완료"}')
        self.assertIn('입력 1,000 / 출력 200', claude_review.usage_details(response.usage, subscription=True))
        self.assertIn('{"summary": "미완료"}', self.log.getvalue())
        with self.assertRaisesRegex(RuntimeError, 'no text in the response .*end_turn'):
            claude_review.summary_of(response)

    def test_a_refused_partial_answer_is_not_printed(self):
        response = self.run_claude(structured_output=None, stop_reason='refusal', result='거절 전 부분')
        self.assertNotIn('거절 전 부분', self.log.getvalue())
        with self.assertRaisesRegex(RuntimeError, 'declined'):
            claude_review.summary_of(response)


class CommentTests(unittest.TestCase):
    def test_the_comment_starts_with_the_marker_and_names_the_commit_and_run(self):
        body = claude_review.comment_body('지적 없음', 'a' * 40, '123/1', '모델: m')
        self.assertTrue(body.startswith(claude_review.MARKER + '\n지적 없음\n'))
        self.assertIn(f"<sub>리뷰한 커밋: {'a' * 40} · 실행: 123/1 · 모델: m · 기준: {claude_review.GUIDE}</sub>", body)

    def test_a_long_review_is_cut_but_keeps_the_footer(self):
        body = claude_review.comment_body('x' * (pr_report.COMMENT_LIMIT + 10), 'a' * 40, '1/1')
        self.assertLessEqual(len(body), pr_report.COMMENT_LIMIT)
        self.assertTrue(body.rstrip().endswith('</sub>'))
        self.assertIn('댓글 길이 한도를 넘어 잘랐습니다', body)


class IdentityTests(unittest.TestCase):
    def test_the_github_oidc_token_is_handed_to_the_sdk(self):
        environ = {'ACTIONS_ID_TOKEN_REQUEST_URL': 'https://token.example/x?api-version=2.0',
                   'ACTIONS_ID_TOKEN_REQUEST_TOKEN': 'request-token'}
        response = mock.MagicMock()
        response.__enter__.return_value = response
        response.read.return_value = json.dumps({'value': 'jwt'}).encode()
        with mock.patch('urllib.request.urlopen', return_value=response) as urlopen:
            claude_review.use_github_identity(environ)
        request = urlopen.call_args.args[0]
        self.assertEqual(request.full_url, 'https://token.example/x?api-version=2.0&audience=https%3A%2F%2Fapi.anthropic.com')
        self.assertEqual(request.get_header('Authorization'), 'Bearer request-token')
        self.assertEqual(environ['ANTHROPIC_IDENTITY_TOKEN'], 'jwt')

    def test_outside_github_actions_nothing_changes(self):
        environ = {}
        claude_review.use_github_identity(environ)
        self.assertEqual(environ, {})

    def test_the_pull_request_text_comes_from_the_api(self):
        request = mock.Mock(return_value={'title': '제목', 'body': None})
        self.assertEqual(claude_review.pull_request_text(request, 'eeoos/airbob', '223'), ('제목', ''))
        request.assert_called_once_with('GET', 'https://api.github.com/repos/eeoos/airbob/pulls/223')
        # 로컬 dry run에는 토큰도 API 호출도 없음
        self.assertEqual(claude_review.pull_request_text(None, 'eeoos/airbob', '223'), ('', ''))


class MainTests(unittest.TestCase):
    def run_main(self, response, post, log, skipped=None, extra=(), token='token'):
        build = dict(side_effect=claude_review.ReviewSkipped(skipped)) if skipped else dict(return_value=('지시', '요청', []))
        argv = ['claude_review.py', '--base', 'a' * 40, '--head', 'b' * 40, '--criteria', 'c' * 40,
                '--pr', '223', '--repository', 'eeoos/airbob', *extra]
        with mock.patch('sys.argv', argv), mock.patch.dict('os.environ', {'GITHUB_TOKEN': token}, clear=True), \
                mock.patch.object(pr_report, 'Repo'), \
                mock.patch.object(claude_review, 'build_request', **build) as build, \
                mock.patch.object(claude_review, 'pull_request_text', return_value=('제목', '본문')), \
                mock.patch.object(claude_review, 'review', return_value=response), \
                mock.patch.object(claude_review.pr_comment, 'github', return_value=post), \
                contextlib.redirect_stdout(log):
            claude_review.main()
        self.assertEqual(build.call_args.kwargs, {'criteria': 'c' * 40})

    def test_a_failed_post_leaves_the_billed_review_in_the_log_with_workflow_commands_stopped(self):
        log = io.StringIO()
        review = message('{"summary": "리뷰 본문\\n::add-mask::x"}')
        with self.assertRaises(OSError):
            self.run_main(review, mock.Mock(side_effect=OSError('HTTP 502')), log)
        self.assertRegex(log.getvalue(), re.compile(
            rf'::stop-commands::([0-9a-f]{{32}})\n{re.escape(claude_review.MARKER)}\n리뷰 본문\n::add-mask::x\n::\1::\n'))

    def test_an_unusable_response_still_logs_its_tokens_and_text(self):
        log = io.StringIO()
        post = mock.Mock()
        with self.assertRaises(RuntimeError):
            self.run_main(message('{"summary": "잘린', stop_reason='max_tokens'), post, log)
        self.assertIn('입력 1,000 / 출력 200', log.getvalue())
        self.assertIn('Unusable response (stop_reason max_tokens):\n{"summary": "잘린\n', log.getvalue())
        post.assert_not_called()

    def test_a_refused_partial_answer_is_not_logged(self):
        log = io.StringIO()
        with self.assertRaisesRegex(RuntimeError, 'declined'):
            self.run_main(message('{"summary": "거절 전 부분', stop_reason='refusal'), mock.Mock(), log)
        self.assertIn('입력 1,000 / 출력 200', log.getvalue())
        self.assertNotIn('거절 전 부분', log.getvalue())

    def test_a_skipped_review_is_logged_like_a_review_and_posted(self):
        log, post = io.StringIO(), mock.Mock()
        self.run_main(message(), post, log, skipped='diff가 한도를 넘습니다')
        self.assertRegex(log.getvalue(), re.escape(f'{claude_review.MARKER}\nClaude 리뷰를 하지 않았습니다: diff가 한도를 넘습니다.\n'))
        self.assertIn('Claude 리뷰를 하지 않았습니다: diff가 한도를 넘습니다.', post.call_args.args[2]['body'])

    def test_an_unreadable_usage_does_not_stop_the_comment(self):
        post = mock.Mock()
        self.run_main(message('{"summary": "리뷰 본문"}', input_tokens=None), post, io.StringIO())
        method, url, payload = post.call_args.args
        self.assertEqual((method, url), ('POST', 'https://api.github.com/repos/eeoos/airbob/issues/223/comments'))
        self.assertIn('리뷰 본문', payload['body'])
        self.assertIn('토큰 정보를 읽지 못함', payload['body'])

    def test_a_subscription_review_is_logged_and_posted_without_calling_the_api(self):
        log, post = io.StringIO(), mock.Mock()
        with mock.patch.object(claude_review, 'review_on_subscription', return_value=message('{"summary": "구독 리뷰"}')):
            self.run_main(None, post, log, extra=['--subscription'])
        self.assertIn(f'{claude_review.MARKER}\n구독 리뷰\n', log.getvalue())
        body = post.call_args.args[2]['body']
        self.assertIn('구독 리뷰', body)
        self.assertIn('실행: 로컬(구독)', body)
        self.assertIn('구독 한도 사용', body)
        self.assertNotIn('추정 비용', body)

    def test_a_subscription_review_needs_the_github_token(self):
        # 토큰이 없으면 PR 제목과 설명이 빠진 요청이 되고 댓글도 달 수 없음
        with mock.patch.object(claude_review, 'review_on_subscription') as review, \
                contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
            self.run_main(None, mock.Mock(), io.StringIO(), extra=['--subscription'], token='')
        review.assert_not_called()


if __name__ == '__main__':
    unittest.main()
