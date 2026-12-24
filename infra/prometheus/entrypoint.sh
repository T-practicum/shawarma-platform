#!/bin/sh
set -eu

PROFILE="${BOTS_COMPOSE_PROFILE:-bots}"
TARGET_FILE="/etc/prometheus/targets/${PROFILE}.json"
if [ ! -f "$TARGET_FILE" ]; then
  echo "Unknown BOTS_COMPOSE_PROFILE: ${PROFILE}" >&2
  exit 1
fi

cp "$TARGET_FILE" /tmp/bots.json
exec /bin/prometheus "$@"
