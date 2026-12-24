"""Проверяем согласованность переменных окружения между Compose, Ansible и .env.example."""

import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]

COMPOSE_PATH = Path("compose.server.yaml")
ENV_EXAMPLE_PATH = Path(".env.example")
PROD_ENV_TEMPLATE_PATH = Path("infra/ansible/roles/deploy_prep/templates/production.env.j2")
GROUP_VARS_PATH = Path("infra/ansible/group_vars/prod.yml")
ANSIBLE_WORKFLOW_PATH = Path(".github/workflows/ansible.yaml")

# Необязательные локальные переопределения с безопасными дефолтами в compose.server.yaml.
OPTIONAL_COMPOSE_OVERRIDES = frozenset({
    "ALERTMANAGER_PORT",
    "GRAFANA_LOCAL_PORT",
    "IMAGE_REGISTRY",
    "IMAGE_TAG",
    "MEDIA_CLEANUP_ENABLED",
    "PROMETHEUS_PORT",
})


def extract_compose_vars(text):
    """Возвращает имена всех переменных ${VAR...} в compose.server.yaml (без экранированных $$)."""
    return set(re.findall(r"(?<!\$)\$\{([A-Z][A-Z0-9_]*)", text))


def extract_env_example_vars(text):
    """Возвращает активные и закомментированные ключи KEY= в .env.example."""
    return set(re.findall(r"^[ \t]*#?[ \t]*([A-Z][A-Z0-9_]+)=", text, re.MULTILINE))


def parse_prod_env_template(text):
    """Разбирает production.env.j2 на ключи, Ansible-переменные и обязательные env-секреты."""
    keys = set(re.findall(r"^([A-Z][A-Z0-9_]+)=", text, re.MULTILINE))
    group_var_refs = set()
    required_env_lookups = set()

    for expr in re.findall(r"\{\{(.*?)\}\}", text):
        expr = expr.strip()
        if "lookup(" in expr:
            env_names = re.findall(r"lookup\(\s*['\"]env['\"]\s*,\s*['\"]([A-Za-z_][A-Za-z0-9_]*)['\"]\s*\)", expr)
            has_default = bool(re.search(r"\|\s*default\(", expr))
            if not has_default:
                required_env_lookups.update(env_names)
            for fallback in re.findall(r"\|\s*default\(\s*([a-z_][a-z0-9_]*)\b", expr):
                if fallback not in {"true", "false", "none"}:
                    group_var_refs.add(fallback)
        elif re.fullmatch(r"[a-z_][a-z0-9_]*", expr):
            group_var_refs.add(expr)

    return keys, group_var_refs, required_env_lookups


def extract_group_vars(text):
    """Возвращает ключи верхнего уровня из infra/ansible/group_vars/prod.yml."""
    return set(re.findall(r"^([a-z_][a-z0-9_]*):", text, re.MULTILINE))


def extract_ansible_checked_secrets(text):
    """Возвращает переменные, проверяемые в шаге Validate required Infisical secrets в ansible.yaml."""
    checked = set()
    for match in re.finditer(r"for\s+var\s+in\s+([^;]+);", text):
        checked.update(match.group(1).split())
    for match in re.finditer(r':\s*"\$\{([A-Za-z_][A-Za-z0-9_]*):\?', text):
        checked.add(match.group(1))
    return checked


def check_env_contract(root=ROOT):
    compose_vars = extract_compose_vars((root / COMPOSE_PATH).read_text(encoding="utf-8"))
    example_vars = extract_env_example_vars((root / ENV_EXAMPLE_PATH).read_text(encoding="utf-8"))
    j2_keys, j2_group_vars, j2_required_envs = parse_prod_env_template(
        (root / PROD_ENV_TEMPLATE_PATH).read_text(encoding="utf-8")
    )
    group_vars = extract_group_vars((root / GROUP_VARS_PATH).read_text(encoding="utf-8"))
    ansible_checked = extract_ansible_checked_secrets(
        (root / ANSIBLE_WORKFLOW_PATH).read_text(encoding="utf-8")
    )

    errors = []
    expected_compose_vars = compose_vars - OPTIONAL_COMPOSE_OVERRIDES

    missing_in_j2 = sorted(expected_compose_vars - j2_keys)
    if missing_in_j2:
        errors.append(
            f"Переменные есть в {COMPOSE_PATH}, но отсутствуют в {PROD_ENV_TEMPLATE_PATH}: "
            + ", ".join(missing_in_j2)
        )

    unused_in_j2 = sorted(j2_keys - compose_vars)
    if unused_in_j2:
        errors.append(
            f"Лишние переменные в {PROD_ENV_TEMPLATE_PATH}, не используемые в {COMPOSE_PATH}: "
            + ", ".join(unused_in_j2)
        )

    missing_in_example = sorted(expected_compose_vars - example_vars)
    if missing_in_example:
        errors.append(
            f"Переменные есть в {COMPOSE_PATH}, но не задокументированы в {ENV_EXAMPLE_PATH}: "
            + ", ".join(missing_in_example)
        )

    missing_group_vars = sorted(j2_group_vars - group_vars)
    if missing_group_vars:
        errors.append(
            f"Шаблон {PROD_ENV_TEMPLATE_PATH} ссылается на переменные, которых нет в {GROUP_VARS_PATH}: "
            + ", ".join(missing_group_vars)
        )

    unchecked_secrets = sorted(j2_required_envs - ansible_checked)
    if unchecked_secrets:
        errors.append(
            f"Обязательные секреты из {PROD_ENV_TEMPLATE_PATH} не проверяются в {ANSIBLE_WORKFLOW_PATH}: "
            + ", ".join(unchecked_secrets)
        )

    if errors:
        raise RuntimeError("\n".join(errors))

    print(
        f"PASS: env contract verified ({len(expected_compose_vars)} Compose vars, "
        f"{len(j2_keys)} Ansible template vars, {len(j2_required_envs)} checked Infisical secrets).",
        flush=True,
    )


if __name__ == "__main__":
    try:
        check_env_contract()
    except (RuntimeError, OSError) as error:
        print(f"FAIL: {error}", file=sys.stderr, flush=True)
        raise SystemExit(1)
