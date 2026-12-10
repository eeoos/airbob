"""GitHub 워크플로의 공급망·배포·진단 계약

보관 AWS 이미지 발행 검사(image-publication-test.sh)가 지키던 운영 계약을 은퇴 때 옮김
진단 계약은 빌드 실패 시 JUnit XML 업로드 단계의 실행 조건과 수집 경로
"""
from pathlib import Path
import re
import unittest

WORKFLOWS = Path(__file__).resolve().parents[2] / '.github' / 'workflows'
PINNED_ACTION = re.compile(r'@[0-9a-f]{40}(\s*#.*)?$')


def read(name):
    return (WORKFLOWS / name).read_text()


def job(workflow, name):
    """`  <name>:`부터 다음 최상위 잡 앞까지"""
    match = re.search(rf'^  {re.escape(name)}:\n(.*?)(?=^  [A-Za-z0-9_-]+:\n|\Z)', workflow, re.M | re.S)
    if match is None:
        raise AssertionError(f'job {name} is missing')
    return match.group(0)


def step_containing(job_text, line):
    """`      - `로 시작하는 단계마다 줄 목록으로 나눠, 주어진 설정 줄이 있는 단계 하나
    설정 줄 전체로 비교해 주석 속 같은 문자열은 일치로 보지 않음
    """
    steps, current = [], None
    for text in job_text.splitlines():
        if text.startswith('      - '):
            current = [text]
            steps.append(current)
        elif current is not None:
            current.append(text)
    matched = [step for step in steps if line in step]
    if len(matched) != 1:
        raise AssertionError(f'expected one step with {line.strip()!r}, found {len(matched)}')
    return matched[0]


class WorkflowTests(unittest.TestCase):
    def test_every_action_is_pinned_by_a_full_commit_sha(self):
        for workflow in sorted(WORKFLOWS.glob('*.yml')):
            for line in workflow.read_text().splitlines():
                uses = re.match(r'\s*(?:-\s+)?uses:\s*([^#\s]+@\S+.*)$', line)
                if uses:
                    with self.subTest(workflow=workflow.name, uses=uses.group(1)):
                        self.assertRegex(uses.group(1), PINNED_ACTION)

    def test_ci_result_requires_every_selected_check(self):
        ci = read('ci.yml')
        result = job(ci, 'result')
        self.assertIn('name: CI result', result)
        self.assertIn('if: always()', result)
        self.assertIn('needs: [scope, app, infrastructure]', result)
        self.assertIn('name: app-jar-${{ github.sha }}', job(ci, 'app'))

    def test_failed_build_keeps_the_junit_reports_of_every_module(self):
        app = job(read('ci.yml'), 'app')
        # 업로드 조건이 기대는 id가 Gradle 빌드 단계의 것
        self.assertIn('        run: ./gradlew build', step_containing(app, '        id: build'))
        upload = step_containing(app, '      - name: Keep the JUnit reports of a failed build')
        for expected in ("        if: ${{ failure() && steps.build.outcome == 'failure' }}",
                         "          path: '**/build/test-results/**/*.xml'"):
            with self.subTest(expected=expected.strip()):
                self.assertIn(expected, upload)

    def test_cd_deploys_the_tested_jar_and_the_published_image_digest(self):
        cd = read('cd.yml')
        self.assertIn('uses: ./.github/workflows/ci.yml', cd)
        self.assertIn('needs: verify', cd)
        self.assertIn('name: app-jar-${{ github.sha }}', cd)
        self.assertIn('IMAGE_DIGEST: ${{ needs.publish-oci-image.outputs.digest }}', cd)
        # CD는 다시 빌드하지 않고 AWS 자격 증명·보관 이미지 명세도 읽지 않음
        self.assertNotRegex(cd, r'gradlew|publish-ecr-image|id-token: write|AWS_IMAGE_PUBLISHER_ROLE_ARN|release\.json')
        # 앱 베이스 이미지는 docker/app/Dockerfile의 APP_BASE_IMAGE 기본값 하나, CD가 덮어쓰지 않음
        self.assertNotRegex(job(cd, 'publish-oci-image'), r'build-args|APP_BASE_IMAGE')

    def test_oci_deployment_reads_ghcr_with_the_workflow_token_only(self):
        deploy = job(read('cd.yml'), 'deploy-oci')
        for expected in ('needs: publish-oci-image', '      packages: read', 'GHCR_TOKEN: ${{ secrets.GITHUB_TOKEN }}',
                         '"$GHCR_TOKEN" | docker login ghcr.io', ' --password-stdin'):
            with self.subTest(expected=expected):
                self.assertIn(expected, deploy)
        self.assertNotRegex(deploy, r'GHCR_PAT|packages: write')


if __name__ == '__main__':
    unittest.main()
