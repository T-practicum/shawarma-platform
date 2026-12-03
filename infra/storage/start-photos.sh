#!/bin/sh
set -eu

: "${MEDIA_S3_BUCKET:?Set MEDIA_S3_BUCKET}"
: "${MEDIA_S3_ACCESS_KEY:?Set MEDIA_S3_ACCESS_KEY}"
: "${MEDIA_S3_SECRET_KEY:?Set MEDIA_S3_SECRET_KEY}"

case "$MEDIA_S3_BUCKET" in
    *[!a-z0-9-]*|-*|*-) echo 'Invalid MEDIA_S3_BUCKET' >&2; exit 1 ;;
esac
case "$MEDIA_S3_ACCESS_KEY" in
    *[!A-Za-z0-9_-]*) echo 'Invalid MEDIA_S3_ACCESS_KEY' >&2; exit 1 ;;
esac
case "$MEDIA_S3_SECRET_KEY" in
    *[!A-Za-z0-9_+=/-]*) echo 'Invalid MEDIA_S3_SECRET_KEY' >&2; exit 1 ;;
esac

umask 077
config=/run/photo-storage/s3.json
cat > "$config" <<EOF
{
  "identities": [{
    "name": "shawarma-app",
    "credentials": [{"accessKey": "$MEDIA_S3_ACCESS_KEY", "secretKey": "$MEDIA_S3_SECRET_KEY"}],
    "actions": ["Read:$MEDIA_S3_BUCKET", "Write:$MEDIA_S3_BUCKET"]
  }]
}
EOF

exec weed -logtostderr=true mini -dir=/data -ip.bind=0.0.0.0 -s3.port=8333 \
    -bucket="$MEDIA_S3_BUCKET" -s3.config="$config" -s3.autoCreateBucket=false \
    -webdav=false -admin.ui=false -admin.allowInsecureBind=false
