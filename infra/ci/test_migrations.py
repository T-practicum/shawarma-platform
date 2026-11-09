"""Проверяем защиту истории в отдельном Git-репозитории без сети."""

import subprocess
import tempfile
import unittest
from pathlib import Path

from migrations import CHANGELOG, check_migration_checksums


class MigrationChecksumsTest(unittest.TestCase):
    def setUp(self):
        # Все коммиты и намеренно испорченные SQL остаются во временной папке.
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.git("init", "--quiet")
        self.sql = self.root / CHANGELOG / "changes/001-initial-schema.sql"
        self.sql.parent.mkdir(parents=True)
        self.sql.write_bytes(b"CREATE TABLE example (id BIGINT);\n")
        self.commit()
        self.base = self.git("rev-parse", "HEAD").strip()

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.root, check=True,
                              capture_output=True, text=True, timeout=30).stdout

    def commit(self):
        self.git("add", ".")
        self.git("-c", "user.name=CI Test", "-c", "user.email=ci@example.invalid",
                 "-c", "commit.gpgsign=false", "commit", "--quiet", "-m", "test fixture")

    def test_unchanged_sql_passes(self):
        check_migration_checksums(self.base, self.root)

    def test_changed_committed_sql_fails_against_original_commit(self):
        self.sql.write_text("CREATE TABLE example (id TEXT);\n")
        self.commit()
        with self.assertRaisesRegex(RuntimeError, "changed or disappeared"):
            check_migration_checksums(self.base, self.root)

    def test_uncommitted_sql_change_fails(self):
        self.sql.write_text(self.sql.read_text() + "\n")
        with self.assertRaisesRegex(RuntimeError, "changed or disappeared"):
            check_migration_checksums(self.base, self.root)

    def test_windows_line_endings_do_not_change_sql_checksum(self):
        original = self.sql.read_bytes().replace(b"\r\n", b"\n")
        self.sql.write_bytes(original.replace(b"\n", b"\r\n"))
        check_migration_checksums(self.base, self.root)

    def test_deleted_or_renamed_sql_fails(self):
        self.sql.rename(self.sql.with_name("renamed.sql"))
        with self.assertRaisesRegex(RuntimeError, "changed or disappeared"):
            check_migration_checksums(self.base, self.root)

    def test_new_migration_is_allowed(self):
        self.sql.with_name("002-add-column.sql").write_text("ALTER TABLE example ADD name TEXT;\n")
        check_migration_checksums(self.base, self.root)

    def test_unknown_baseline_fails_instead_of_skipping(self):
        with self.assertRaisesRegex(RuntimeError, "Git:"):
            check_migration_checksums("missing-base", self.root)


if __name__ == "__main__":
    unittest.main()
