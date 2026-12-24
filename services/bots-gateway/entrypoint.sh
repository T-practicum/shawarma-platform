#!/bin/sh
set -eu

if [ "${MAX_ENABLED:-false}" = "true" ]; then
  exec java -Djavax.net.ssl.trustStore=/app/max-cacerts -Djavax.net.ssl.trustStorePassword=changeit -jar /app/app.jar "$@"
fi

exec java -jar /app/app.jar "$@"
