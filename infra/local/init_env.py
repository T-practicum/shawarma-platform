"""Готовит локальный .env и заполняет пустые секреты."""

import base64
import re
import secrets
import tempfile
from pathlib import Path


DOTENV = Path(__file__).resolve().parents[2] / ".env"


def init_env():
    source = DOTENV if DOTENV.exists() else DOTENV.with_name(".env.example")
    original = source.read_text(encoding="utf-8")
    content = original

    # Заполняем пустые и отсутствующие настройки, сохраняя существующие значения и комментарии.
    for key, value in {
        "DB_PASSWORD": secrets.token_hex(32),
        "JWT_SECRET": base64.b64encode(secrets.token_bytes(32)).decode("ascii"),
        "GRAFANA_PASSWORD": secrets.token_urlsafe(18),
        "MEDIA_S3_COMPOSE_PROFILE": "local",
        "MEDIA_S3_ENDPOINT": "http://photo-storage:8333",
        "MEDIA_S3_ACCESS_KEY": "shawarma-" + secrets.token_hex(8),
        "MEDIA_S3_SECRET_KEY": secrets.token_hex(32),
    }.items():
        assignment = rf"^([ \t]*(?:export[ \t]+)?{key}[ \t]*=)"
        if re.search(assignment, content, re.MULTILINE):
            content = re.sub(
                rf"{assignment}(?:[ \t]*(?:\"\"|''))?(?P<comment>[ \t]+#[^\n]*)?[ \t]*$",
                lambda match: match[1] + value + (match["comment"] or ""),
                content, flags=re.MULTILINE,
            )
        else:
            content = content.rstrip("\n") + f"\n{key}={value}\n"

    if source != DOTENV or content != original:
        # Временный файл имеет права 0600. Заменяем .env только после полной записи.
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=DOTENV.parent, delete=False) as file:
            temporary = Path(file.name)
            try:
                file.write(content)
                file.close()
                temporary.replace(DOTENV)
            finally:
                temporary.unlink(missing_ok=True)
        print("Окружение: .env готов, локальные настройки и секреты заполнены.")
    else:
        print("Окружение: используется существующий .env.")


if __name__ == "__main__":
    init_env()
