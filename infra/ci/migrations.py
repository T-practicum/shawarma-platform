"""Проверяем неизменность SQL-миграций относительно локального Git-коммита."""

import argparse
import hashlib
import os
import subprocess
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
CHANGELOG = "src/main/resources/db/changelog"


def git(root, *args):
    # Аргументы передаём без shell: имя ветки не должно превращаться в команду ОС.
    result = subprocess.run(["git", *args], cwd=root, capture_output=True, timeout=30)
    if result.returncode:
        raise RuntimeError("Git: " + result.stderr.decode(errors="replace").strip())
    return result.stdout


def check_migration_checksums(base=None, root=ROOT):
    base = base or os.environ.get("MIGRATION_BASE") or "HEAD"
    # Сначала получаем точный коммит. Здесь нет fetch: отсутствующую историю не пропускаем.
    commit = git(root, "rev-parse", "--verify", "--end-of-options", base + "^{commit}").decode().strip()
    paths = git(root, "ls-tree", "-r", "--name-only", "-z", commit, "--", CHANGELOG)
    paths = [Path(os.fsdecode(path)) for path in paths.split(b"\0") if path.endswith(b".sql")]
    changed = []
    for path in paths:
        current = root / path
        # Удаление, переименование и замена ссылкой тоже нарушают сохранность истории.
        if not current.is_file() or current.is_symlink():
            changed.append(str(path))
            continue
        previous = git(root, "show", f"{commit}:{path.as_posix()}")
        # Windows может заменить LF на CRLF при checkout; такое преобразование не меняет SQL.
        old_digest = hashlib.sha256(previous.replace(b"\r\n", b"\n")).digest()
        new_digest = hashlib.sha256(current.read_bytes().replace(b"\r\n", b"\n")).digest()
        if old_digest != new_digest:
            changed.append(str(path))
    if changed:
        raise RuntimeError("Previously recorded SQL migrations changed or disappeared; add a new migration instead:\n"
                           + "\n".join(changed))
    # Кроме CRLF/LF, сравнение побайтное: это строже нормализации Liquibase.
    print(f"PASS: migration file checksums match {commit[:12]} ({len(paths)} existing SQL files).", flush=True)
    if not paths:
        print("NOTE: the baseline has no SQL migrations; historical checksum comparison is empty.", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Check existing migration file checksums without remote Git access")
    parser.add_argument("--base", help="Git commit/ref; defaults to MIGRATION_BASE or local HEAD")
    args = parser.parse_args()
    try:
        check_migration_checksums(args.base)
    except (RuntimeError, OSError, subprocess.TimeoutExpired) as error:
        parser.exit(1, f"FAIL: {error}\n")
