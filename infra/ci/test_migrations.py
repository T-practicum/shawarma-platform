"""Проверяем защиту истории в отдельном Git-репозитории без сети."""

import subprocess
import tempfile
import unittest
from pathlib import Path

from migrations import CHANGELOG, GATEWAY_SQL, check_migration_checksums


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

    def test_gateway_only_allows_appending_new_changesets(self):
        gateway = self.root / GATEWAY_SQL
        gateway.parent.mkdir(parents=True)
        original = b"--liquibase formatted sql\n\n--changeset bots:1\nSELECT 1;\n"
        gateway.write_bytes(original)
        self.commit()
        base = self.git("rev-parse", "HEAD").strip()
        extra = b"\n--changeset bots:2\nSELECT 2;\n"
        gateway.write_bytes((original + extra).replace(b"\n", b"\r\n"))
        check_migration_checksums(base, self.root)
        for invalid in (original.replace(b"SELECT 1", b"SELECT 0") + extra,
                        original + b"SELECT 3;\n" + extra,
                        original + b"--changeset-wrong\nSELECT 4;\n"):
            gateway.write_bytes(invalid)
            with self.assertRaisesRegex(RuntimeError, "gateway.sql"):
                check_migration_checksums(base, self.root)
        gateway.unlink()
        with self.assertRaisesRegex(RuntimeError, "gateway.sql"):
            check_migration_checksums(base, self.root)


if __name__ == "__main__":
    unittest.main()
