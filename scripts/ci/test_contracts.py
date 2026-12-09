from pathlib import Path
import subprocess
import tempfile
import unittest

import contracts

MIGRATION = contracts.MIGRATION_DIR


class TempRepo:
    def __init__(self, directory):
        self.root = Path(directory)
        self.git('init', '-q')
        self.git('config', 'user.name', 'CI test')
        self.git('config', 'user.email', 'ci@example.invalid')

    def git(self, *args):
        return subprocess.check_output(['git', '-C', str(self.root), *args], stderr=subprocess.PIPE).decode().strip()

    def write(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)

    def commit(self, message):
        self.git('add', '-A')
        self.git('commit', '-qm', message)
        return self.git('rev-parse', 'HEAD')


class MigrationTests(unittest.TestCase):
    def changes(self, mutate):
        with tempfile.TemporaryDirectory() as directory:
            repo = TempRepo(directory)
            repo.write(MIGRATION + 'V1__init.sql', 'create table a (id bigint);')
            base = repo.commit('base')
            mutate(repo)
            head = repo.commit('change')
            return contracts.name_status(f'{base}...{head}', repo.git)

    def test_new_migrations_and_other_files_are_allowed(self):
        def add(repo):
            repo.write(MIGRATION + 'V2__add_b.sql', 'create table b (id bigint);')
            repo.write('docs/notes.md', 'notes')
        entries = self.changes(add)
        self.assertEqual(sorted(entries), [('A', MIGRATION + 'V2__add_b.sql'), ('A', 'docs/notes.md')])
        self.assertEqual(contracts.applied_migration_violations(entries), [])

    def test_editing_deleting_or_renaming_an_applied_migration_is_rejected(self):
        cases = {
            'edit': (lambda repo: repo.write(MIGRATION + 'V1__init.sql', 'create table a (id bigint, name text);'),
                     [MIGRATION + 'V1__init.sql: applied migrations are roll-forward only (M)']),
            'delete': (lambda repo: (repo.root / MIGRATION / 'V1__init.sql').unlink(),
                       [MIGRATION + 'V1__init.sql: applied migrations are roll-forward only (D)']),
            'rename': (lambda repo: (repo.root / MIGRATION / 'V1__init.sql').rename(repo.root / MIGRATION / 'V1__first.sql'),
                       [MIGRATION + 'V1__init.sql: applied migrations are roll-forward only (D)']),
        }
        for name, (mutate, expected) in cases.items():
            with self.subTest(name=name):
                self.assertEqual(contracts.applied_migration_violations(self.changes(mutate)), expected)

    def test_unexpected_diff_output_fails_loudly(self):
        with self.assertRaises(ValueError):
            contracts.name_status('a...b', lambda *args: 'M\0only-a-status-without-a-path\0A\0')


if __name__ == '__main__':
    unittest.main()
