from pathlib import Path
import subprocess
import tempfile
import unittest

import check_result
import scope


class ScopeTests(unittest.TestCase):
    def test_docs_and_frozen_dns_terraform_do_not_run_or_deploy_application(self):
        # 운영 DNS Terraform은 동결해 검사 없음(2026-12-09 보관 도구 은퇴 결정)
        self.assertEqual(scope.classify(['docs/performance/cache.md', 'README.md',
            'infra/aws/foundation/dns.tf', 'infra/aws/dns/records.tf',
            'CLAUDE.md', 'AGENTS.md', 'GLOSSARY.md', '.claude/rules/reservation.md',
            '.editorconfig', '.git-blame-ignore-revs']),
            dict(app=False, infrastructure=False, oci=False))

    def test_openspec_artifacts_and_configuration_run_no_checks(self):
        # 명세·변경 산출물과 에이전트 설정이라 앱 빌드와 인프라에 영향 없음
        for path in ('openspec/config.yaml', 'openspec/specs/coupon-issuance/spec.md',
                     'openspec/changes/example/.openspec.yaml'):
            with self.subTest(path=path):
                self.assertEqual(scope.classify([path]), dict(app=False, infrastructure=False, oci=False))

    def test_formatter_configuration_runs_the_java_build_without_deploying(self):
        self.assertEqual(scope.classify(['config/formatter/naver-eclipse-formatter.xml']),
            dict(app=True, infrastructure=False, oci=False))

    def test_api_guides_are_documentation_only(self):
        # REST Docs HTML의 원본은 core/core-api/src/docs, docs/api에는 사용 가이드만 존재
        for path in ('docs/api/README.md', 'docs/api/settlements.md'):
            with self.subTest(path=path):
                self.assertEqual(scope.classify([path]), dict(app=False, infrastructure=False, oci=False))

    def test_application_change_does_not_wait_for_unrelated_aws_tools(self):
        self.assertEqual(scope.classify(['core/core-api/src/main/java/example/Service.java']),
            dict(app=True, infrastructure=False, oci=True))
        self.assertEqual(scope.classify(['core/core-api/src/test/java/example/ServiceTest.java']),
            dict(app=True, infrastructure=False, oci=False))

    def test_rest_docs_source_ships_but_documentation_tests_wait_for_the_next_deployment(self):
        # bootJar가 asciidoctor HTML을 static/docs에 넣어 AsciiDoc 원본은 main 코드처럼 배포
        self.assertEqual(scope.classify(['core/core-api/src/docs/asciidoc/index.adoc']),
            dict(app=True, infrastructure=False, oci=True))
        # 문서를 JAR에 넣는 모듈은 core-api뿐
        self.assertEqual(scope.classify(['support/logging/src/docs/asciidoc/index.adoc']),
            dict(app=True, infrastructure=False, oci=False))
        # 문서 테스트는 공개 문구만 바꿔 다음 배포 때 함께 반영(사용자 결정)
        self.assertEqual(scope.classify([
            'core/core-api/src/test/java/kr/kro/airbob/core/api/controller/v1/settlement/SettlementControllerTest.java',
            'core/core-api/src/test/resources/org/springframework/restdocs/templates/asciidoctor/response-fields.snippet',
            'tests/api-docs/src/main/java/kr/kro/airbob/test/api/RestDocsUtils.java']),
            dict(app=True, infrastructure=False, oci=False))

    def test_shipped_modules_deploy_but_test_support_modules_do_not(self):
        for path in ('clients/client-example/src/main/java/example/Client.java',
                     'support/monitoring/src/main/resources/monitoring.yml'):
            with self.subTest(path=path):
                self.assertTrue(scope.classify([path])['oci'])
        self.assertEqual(scope.classify(['tests/api-docs/src/main/java/example/RestDocsTest.java']),
            dict(app=True, infrastructure=False, oci=False))
        # 테스트 지원 모듈의 빌드 파일은 다른 빌드 파일처럼 모든 검사를 실행하지만 배포 대상 없음
        self.assertEqual(scope.classify(['tests/api-docs/build.gradle']),
            dict(app=True, infrastructure=True, oci=False))

    def test_shared_schema_configuration_and_workflow_inputs_run_all_checks(self):
        for path in ['core/core-api/src/main/resources/db/migration/V32__example.sql',
                     'core/core-api/src/main/resources/application.yaml', 'build.gradle',
                     'core/core-api/build.gradle', 'gradle/libs.versions.toml',
                     'docker-compose.yml', '.github/workflows/cd.yml', 'scripts/ci/scope.py']:
            with self.subTest(path=path):
                selected = scope.classify([path])
                self.assertTrue(all(selected[group] for group in ('app', 'infrastructure')))

    def test_only_the_frozen_dns_roots_skip_checks_under_infra_aws(self):
        # 동결한 두 루트 밖의 새 Terraform은 미분류 경로처럼 모든 검사 실행
        self.assertEqual(scope.classify(['infra/aws/production-dns/main.tf']),
            dict(app=True, infrastructure=True, oci=False))

    def test_mysql_init_script_test_runs_infrastructure_check_without_deploying(self):
        self.assertEqual(scope.classify(['docker/mysql/tests/init-script-test.sh']),
            dict(app=True, infrastructure=True, oci=False))
        self.assertTrue(scope.classify(['docker/mysql/init/01-create-infrastructure-users.sh'])['oci'])

    def test_deployment_scripts_and_unknown_code_are_not_silently_skipped(self):
        for path in scope.DEPLOYMENT_SCRIPTS:
            with self.subTest(path=path):
                self.assertTrue(all(scope.classify([path])[key] for key in ('app', 'infrastructure', 'oci')))
        self.assertEqual(scope.classify(['new-runtime/tool.py']),
            dict(app=True, infrastructure=True, oci=False))

    def test_real_git_diff_detects_deleted_runtime_files_and_more_than_300_changes(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            def git(*args):
                return subprocess.check_output(['git', '-C', str(root), *args], stderr=subprocess.PIPE).decode().strip()
            git('init', '-q')
            git('config', 'user.name', 'CI test')
            git('config', 'user.email', 'ci@example.invalid')
            source = root / 'core/core-api/src/main/java/Removed.java'
            source.parent.mkdir(parents=True)
            source.write_text('class Removed {}')
            git('add', '.'); git('commit', '-qm', 'base')
            before = git('rev-parse', 'HEAD')
            source.unlink()
            (root / 'docs').mkdir()
            for i in range(305):
                (root / f'docs/{i}.md').write_text('documentation')
            git('add', '.'); git('commit', '-qm', 'delete source and update docs')
            after = git('rev-parse', 'HEAD')
            for name, event in [('push', dict(ref='refs/heads/main', before=before, after=after)),
                ('pull_request', {'pull_request': {'base': {'sha': before}, 'head': {'sha': after}}})]:
                paths = scope.changed_paths(name, event, after, git)
                self.assertEqual(len(paths), 306)
                self.assertTrue(scope.classify(paths)['oci'])

    def test_missing_commits_and_checkout_mismatch_fail(self):
        sha = 'a' * 40
        event = dict(ref='refs/heads/main', before='0' * 40, after=sha)
        with self.assertRaises(ValueError):
            scope.changed_paths('push', event, sha, lambda *args: sha)
        event['before'] = 'b' * 40
        with self.assertRaises(ValueError):
            scope.changed_paths('push', event, sha, lambda *args: 'c' * 40)
        def failed(*args):
            if args[0] == 'rev-parse': return sha
            raise subprocess.CalledProcessError(1, 'git')
        with self.assertRaises(subprocess.CalledProcessError):
            scope.changed_paths('push', event, sha, failed)


class ResultTests(unittest.TestCase):
    def needs(self):
        return {'scope': {'result': 'success', 'outputs': {'app': 'true', 'infrastructure': 'false'}},
                'app': {'result': 'success'}, 'infrastructure': {'result': 'skipped'}}

    def test_only_intentionally_unselected_checks_may_be_skipped(self):
        check_result.verify(self.needs())
        for result in ('failure', 'cancelled', 'skipped'):
            needs = self.needs(); needs['app']['result'] = result
            with self.assertRaises(ValueError): check_result.verify(needs)

    def test_scope_failure_or_missing_output_cannot_report_success(self):
        needs = self.needs(); needs['scope']['result'] = 'failure'
        with self.assertRaises(ValueError): check_result.verify(needs)
        needs = self.needs(); needs['scope']['outputs']['app'] = ''
        with self.assertRaises(ValueError): check_result.verify(needs)


if __name__ == '__main__':
    unittest.main()
