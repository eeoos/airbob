"""CI가 모든 변경에 지키게 하는 계약

- 적용된 Flyway 마이그레이션(base 쪽에 있던 V 파일)은 고치거나 지우지 않음
"""
import argparse
import json
import os
from pathlib import Path
import scope

MIGRATION_DIR = 'core/core-api/src/main/resources/db/migration/'


def name_status(comparison, read_git=scope.git):
    """검증된 범위의 `git diff --name-status --no-renames` (status, path) 쌍"""
    tokens = [t for t in read_git('diff', '--name-status', '--no-renames', '-z', comparison, '--').split('\0') if t]
    if len(tokens) % 2:
        raise ValueError('unexpected git diff --name-status output')
    return list(zip(tokens[0::2], tokens[1::2]))


def applied_migration_violations(entries):
    """base 쪽에 있던 마이그레이션의 수정·삭제, 이름 변경은 D + A로 나타남"""
    return [f'{path}: applied migrations are roll-forward only ({status})'
            for status, path in entries
            if path.startswith(MIGRATION_DIR) and status[0] in 'MDT']


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', help='check a local range BASE...HEAD instead of the CI event')
    parser.add_argument('--head', help='commit to check with --base (default: HEAD)')
    args = parser.parse_args()

    problems = []
    if args.base:
        problems += applied_migration_violations(name_status(f'{args.base}...{args.head or "HEAD"}'))
    else:
        name, sha = os.environ['GITHUB_EVENT_NAME'], os.environ['GITHUB_SHA']
        if name in ('pull_request', 'push'):
            event = json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text())
            problems += applied_migration_violations(name_status(scope.comparison_range(name, event, sha)))
        else:
            print(f'No base commit for {name}; nothing to check.')
    if problems:
        print('Contract violations:')
        for problem in problems:
            print(f'- {problem}')
        raise SystemExit(1)
    print('Applied migrations are unchanged.')


if __name__ == '__main__':
    main()
