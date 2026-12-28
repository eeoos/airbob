#!/bin/sh
# 로컬 이미지 저장소의 버킷 생성과 설정, 여러 번 실행해도 같은 결과
# 설정을 통째로 바꾸므로 운영 버킷에는 실행 금지

set -eu

ENDPOINT="${IMAGE_STORAGE_ENDPOINT:?IMAGE_STORAGE_ENDPOINT must be set}"
BUCKET="${IMAGE_STORAGE_BUCKET:?IMAGE_STORAGE_BUCKET must be set}"
CONFIG_DIR="$(dirname "$0")"

s3api() {
  aws --endpoint-url "$ENDPOINT" s3api "$@"
}

if ! s3api head-bucket --bucket "$BUCKET" >/dev/null 2>&1; then
  s3api create-bucket --bucket "$BUCKET" \
    --create-bucket-configuration "LocationConstraint=$AWS_REGION" >/dev/null
fi

s3api put-bucket-cors --bucket "$BUCKET" \
  --cors-configuration "file://$CONFIG_DIR/cors.json"
s3api put-bucket-lifecycle-configuration --bucket "$BUCKET" \
  --lifecycle-configuration "file://$CONFIG_DIR/lifecycle.json" >/dev/null
s3api put-bucket-policy --bucket "$BUCKET" \
  --policy "file://$CONFIG_DIR/local-read-policy.json"

echo "Image storage bootstrap completed successfully."
