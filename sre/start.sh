#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
if [[ ! -f .env ]]; then
  echo 'Скопируйте sre/.env.example в sre/.env и задайте DB_PASSWORD.' >&2
  exit 1
fi
docker compose --env-file .env -f compose.yaml up -d --build --wait --wait-timeout 180
docker compose --env-file .env -f compose.yaml ps
