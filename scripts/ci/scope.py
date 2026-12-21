"""Git의 전체 diff로 검사 선택, 잘리는 PR 파일 API는 쓰지 않음"""
import json
import os
from pathlib import Path
import re
import subprocess

DEPLOYMENT_SCRIPTS = {
    'scripts/deploy-oci.sh', 'scripts/sync-oci-deployment-assets.sh',
    'scripts/preflight-reservation-inventory-cutover.sh',
    'scripts/reindex-accommodations.sh', 'scripts/init-ssl.sh',
}
BUILD_FILES = {'build.gradle', 'settings.gradle', 'gradlew', 'gradlew.bat', 'gradle.properties'}
# Gradle 모듈은 <그룹>/<모듈>/ 형태(core/core-api, storage/db-core, clients/*, support/*, tests/*)
MODULE = r'(?:core|storage|clients|support|tests)/[^/]+/'
MODULE_BUILD_FILE = re.compile(MODULE + r'build\.gradle$')
# 이 그룹들의 main 코드는 앱 JAR에 들어가고 tests/* 모듈은 테스트 전용
SHIPPED_MAIN = re.compile(r'(?:core|storage|clients|support)/[^/]+/src/main/')
# core-api의 bootJar가 이 AsciiDoc 원본으로 만든 API 문서 HTML을 static/docs에 넣음
SHIPPED_DOCS = 'core/core-api/src/docs/'
TEST_MODULES = 'tests/'
MODULE_MAIN_RESOURCES = re.compile(MODULE + r'src/main/resources/')
MODULE_SOURCES = re.compile(MODULE + r'src/')
OCI_PREFIXES = ('gradle/', 'docker/app/', 'docker/debezium/',
                'docker/elasticsearch/', 'docker/kafka/', 'docker/mysql/init/',
                'docker/logstash/', 'docker/nginx/', 'monitoring/')
OCI_FILES = BUILD_FILES | DEPLOYMENT_SCRIPTS | {'docker-compose.oci.yml'}
# 동결한 운영 DNS Terraform은 검사 없음(2026-12-09 보관 도구 은퇴 결정)
FROZEN_INFRA = ('infra/aws/foundation/', 'infra/aws/dns/')
FORMATTER_CONFIG = 'config/formatter/'


def is_build_file(path):
    return path in BUILD_FILES or bool(MODULE_BUILD_FILE.match(path))


def classify(paths):
    selected = dict(app=False, infrastructure=False, oci=False)
    for path in paths:
        # 테스트 전용 모듈의 빌드 파일은 아래 검사를 돌리지만 JAR는 바뀌지 않음
        oci = (path in OCI_FILES or (is_build_file(path) and not path.startswith(TEST_MODULES))
               or path.startswith(OCI_PREFIXES) or bool(SHIPPED_MAIN.match(path)) or path.startswith(SHIPPED_DOCS))
        selected['oci'] |= oci
        if path.startswith(('docs/', 'openspec/', '.claude/rules/', *FROZEN_INFRA)) or path in {
            'README.md', 'AGENTS.md', 'CLAUDE.md', 'GLOSSARY.md', 'scripts/README.md', '.gitattributes', '.gitignore',
            'LICENSE', '.editorconfig', '.git-blame-ignore-revs',
        }:
            continue
        if path.startswith(FORMATTER_CONFIG):
            # Java 빌드의 spotlessCheck가 읽지만 앱 JAR는 바뀌지 않음
            selected['app'] = True
        elif path.startswith(('.github/', 'scripts/ci/')) or is_build_file(path) or path.startswith('gradle/'):
            selected.update(app=True, infrastructure=True)
        elif path.startswith(('docker/', 'monitoring/')) or path.startswith('docker-compose') or path in DEPLOYMENT_SCRIPTS:
            selected.update(app=True, infrastructure=True)
        elif MODULE_MAIN_RESOURCES.match(path):
            selected.update(app=True, infrastructure=True)
        elif MODULE_SOURCES.match(path):
            selected['app'] = True
        else:
            # 새 코드 위치는 의존 관계를 분류하기 전까지 모든 검사 실행
            selected.update(app=True, infrastructure=True)
        selected['app'] |= oci
    return selected


def git(*args):
    return subprocess.check_output(['git', *args], stderr=subprocess.PIPE, timeout=60).decode().strip()


def require_sha(value):
    if not isinstance(value, str) or not re.fullmatch(r'[0-9a-f]{40}', value) or value == '0' * 40:
        raise ValueError('missing or invalid commit')
    return value


def comparison_range(event_name, event, sha, read_git=git):
    """검사한 변경의 검증된 Git 범위, PR은 base...merge, main push는 before..after"""
    require_sha(sha)
    if read_git('rev-parse', 'HEAD') != sha:
        raise ValueError('checkout does not match the tested commit')
    if event_name == 'pull_request':
        before = require_sha(event['pull_request']['base']['sha'])
        head = require_sha(event['pull_request']['head']['sha'])
        read_git('merge-base', '--is-ancestor', head, sha)
        comparison = before + '...' + sha
    elif event_name == 'push':
        if event['ref'] != 'refs/heads/main' or event['after'] != sha:
            raise ValueError('deployment checks require the exact main push')
        before = require_sha(event['before'])
        comparison = before + '..' + sha
    else:
        raise ValueError('unsupported CI event')
    read_git('cat-file', '-e', before + '^{commit}')
    return comparison


def changed_paths(event_name, event, sha, read_git=git):
    comparison = comparison_range(event_name, event, sha, read_git)
    return [p for p in read_git('diff', '--name-only', '--no-renames', '-z', comparison, '--').split('\0') if p]


def main():
    event = json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text())
    name, sha = os.environ['GITHUB_EVENT_NAME'], os.environ['GITHUB_SHA']
    selected = classify(changed_paths(name, event, sha))
    with open(os.environ['GITHUB_OUTPUT'], 'a') as output:
        for key, value in selected.items():
            output.write(f'{key}={str(value).lower()}\n')
    print(json.dumps(selected, sort_keys=True))


if __name__ == '__main__':
    main()
