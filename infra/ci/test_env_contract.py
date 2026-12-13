"""Проверяем работу валидатора согласованности переменных окружения."""

import tempfile
import unittest
from pathlib import Path

from env_contract import (
    ANSIBLE_WORKFLOW_PATH,
    COMPOSE_PATH,
    ENV_EXAMPLE_PATH,
    GROUP_VARS_PATH,
    PROD_ENV_TEMPLATE_PATH,
    check_env_contract,
)


class EnvContractTest(unittest.TestCase):
    def make_fixture(
        self,
        compose="environment:\n  DB_NAME: ${DB_NAME:-shawarma}\n  DB_PASSWORD: ${DB_PASSWORD:?Set DB_PASSWORD}\n",
        env_example="DB_NAME=shawarma\nDB_PASSWORD=\n",
        prod_j2="DB_NAME={{ db_name }}\nDB_PASSWORD={{ lookup('env', 'DB_PASSWORD') }}\n",
        group_vars="db_name: shawarma\n",
        ansible_wf='for var in DB_PASSWORD; do\n  : "${!var:?missing}"\ndone\n',
    ):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        root = Path(directory.name)
        for rel, content in [
            (COMPOSE_PATH, compose),
            (ENV_EXAMPLE_PATH, env_example),
            (PROD_ENV_TEMPLATE_PATH, prod_j2),
            (GROUP_VARS_PATH, group_vars),
            (ANSIBLE_WORKFLOW_PATH, ansible_wf),
        ]:
            target = root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        return root

    def test_real_repository_passes(self):
        check_env_contract()

    def test_missing_var_in_production_template_fails(self):
        root = self.make_fixture(
            compose="environment:\n  DB_NAME: ${DB_NAME}\n  NEW_SECRET: ${NEW_SECRET:?Set NEW_SECRET}\n",
            env_example="DB_NAME=shawarma\nDB_PASSWORD=\nNEW_SECRET=\n",
        )
        with self.assertRaisesRegex(RuntimeError, "NEW_SECRET"):
            check_env_contract(root)

    def test_missing_var_in_env_example_fails(self):
        root = self.make_fixture(env_example="DB_NAME=shawarma\n")
        with self.assertRaisesRegex(RuntimeError, "DB_PASSWORD"):
            check_env_contract(root)

    def test_missing_group_var_fails(self):
        root = self.make_fixture(group_vars="")
        with self.assertRaisesRegex(RuntimeError, "db_name"):
            check_env_contract(root)

    def test_unchecked_required_secret_in_ansible_workflow_fails(self):
        root = self.make_fixture(ansible_wf="for var in OTHER_SECRET; do\n  echo $var\ndone\n")
        with self.assertRaisesRegex(RuntimeError, "DB_PASSWORD"):
            check_env_contract(root)

    def test_unused_var_in_production_template_fails(self):
        root = self.make_fixture(
            prod_j2="DB_NAME={{ db_name }}\nDB_PASSWORD={{ lookup('env', 'DB_PASSWORD') }}\nSTALE_VAR=1\n"
        )
        with self.assertRaisesRegex(RuntimeError, "STALE_VAR"):
            check_env_contract(root)
