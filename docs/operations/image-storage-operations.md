# 이미지 저장소 운영

숙소, 리뷰, 쿠폰 이벤트의 이미지는 S3 버킷 하나에 둔다. 브라우저는 앱이 서명한 주소로 임시 경로에 직접 올리고, 앱은 확정할 때 검사한 파일만 최종 경로로 복사한다. 결정과 이유는 OpenSpec 변경 `image-presigned-upload`의 design에 있다.

| 경로 | 쓰는 쪽 | 공개 | 지우는 쪽 |
|---|---|---|---|
| `uploads/{최종 경로}/{upload_id}` | 서명한 주소를 받은 브라우저 | 공개하지 않음 | 확정한 앱. 남은 파일은 버킷의 만료 규칙 |
| `accommodationInfos/{id}/`, `reviews/{id}/`, `promotions/{id}/` | 앱 | CloudFront | 앱 |

운영 버킷은 Terraform이 만들지 않았다. 이 문서의 운영 버킷 설정은 사람이 직접 적용한다.

## 로컬에서 쓰기

로컬 프로필은 기본값이면 실제 S3를 가리킨다. 실제 버킷에 쓰지 않으려면 compose의 이미지 저장소(RustFS)를 띄우고 `.env`를 바꾼다.

```bash
docker compose up -d image-storage image-storage-init
```

| 변수 | 로컬 저장소를 쓸 때의 값 |
|---|---|
| `AWS_S3_ENDPOINT` | `http://localhost:9000` |
| `AWS_S3_PATH_STYLE_ACCESS_ENABLED` | `true` |
| `AWS_S3_BUCKET_NAME` | `airbob-dev` |
| `AWS_ACCESS_KEY_ID` | `airbob-local` |
| `AWS_SECRET_ACCESS_KEY` | `airbob-local-secret` |
| `CLOUDFRONT_DOMAIN` | `http://localhost:9000/airbob-dev` |

- `AWS_S3_ENDPOINT`를 비우고 `AWS_S3_PATH_STYLE_ACCESS_ENABLED`를 빼면 다시 실제 S3를 쓴다. 버킷, 키, 도메인도 함께 되돌린다.
- `AWS_REGION`은 기본값 `ap-northeast-2`를 그대로 둔다. 저장소의 리전과 다르면 요청이 거절된다.
- `image-storage-init`은 버킷이 없으면 만들고 `docker/image-storage/`의 설정을 적용한다. 다시 실행해도 된다.

| 파일 | 쓰는 곳 |
|---|---|
| `cors.json`, `lifecycle.json` | 로컬과 운영 |
| `local-read-policy.json`, `init-bucket.sh` | 로컬만. 운영에 적용하면 기존 정책과 설정이 사라진다 |

## 운영 버킷 설정

CORS, 만료 규칙, 버킷 정책을 적용하는 명령은 모두 기존 설정을 통째로 바꾼다. 반드시 지금 설정을 먼저 저장하고, 거기에 합쳐서 적용한다. 지금 운영 앱은 `uploads/`를 쓰지 않으므로 배포보다 먼저 적용해도 된다.

명령은 저장소 루트에서 버킷을 관리할 수 있는 계정으로 실행한다. 백업 폴더는 저장소 밖에 둔다.

### 1. 지금 설정을 저장한다

```bash
BUCKET=<운영 버킷 이름>
BACKUP=<저장소 밖의 폴더>

aws s3api get-bucket-cors --bucket "$BUCKET" > "$BACKUP/cors.before.json"
aws s3api get-bucket-lifecycle-configuration --bucket "$BUCKET" > "$BACKUP/lifecycle.before.json"
aws s3api get-bucket-policy --bucket "$BUCKET" --query Policy --output text > "$BACKUP/policy.before.json"
aws s3api get-public-access-block --bucket "$BUCKET"
aws s3api get-bucket-versioning --bucket "$BUCKET"
aws s3api get-bucket-encryption --bucket "$BUCKET"
```

`AccessDenied`처럼 아래에 없는 오류가 나면 설정이 없다고 보지 말고 멈춘다. 설정이 없다는 오류를 받은 것만 빈 설정을 적는다.

```bash
echo '{"CORSRules": []}' > "$BACKUP/cors.before.json"    # NoSuchCORSConfiguration일 때만
echo '{"Rules": []}' > "$BACKUP/lifecycle.before.json"   # NoSuchLifecycleConfiguration일 때만
```

`NoSuchBucketPolicy`는 버킷 정책이 없다는 뜻이다.

### 2. CORS를 합쳐 적용한다

먼저 합친 결과를 만든다. 저장한 파일이 없거나 비었으면 오류로 멈춘다.

```bash
jq -s 'if length == 2 and (.[0].CORSRules | type) == "array"
  then {CORSRules: (.[0].CORSRules + .[1].CORSRules)} else error("저장한 CORS 설정이 없음") end' \
  "$BACKUP/cors.before.json" docker/image-storage/cors.json > "$BACKUP/cors.after.json" \
  && jq . "$BACKUP/cors.after.json"
```

기존 규칙이 모두 남아 있고 새 규칙이 한 번만 있는지 본 뒤 적용한다.

```bash
[ -s "$BACKUP/cors.after.json" ] \
  && aws s3api put-bucket-cors --bucket "$BUCKET" --cors-configuration "file://$BACKUP/cors.after.json" \
  && aws s3api get-bucket-cors --bucket "$BUCKET"
```

### 3. 만료 규칙을 합쳐 적용한다

같은 방법으로 합친 결과를 만든다. 이름이 `expire-unconfirmed-uploads`인 규칙은 새 규칙으로 바뀌므로 다시 실행해도 된다.

```bash
jq -s 'if length == 2 and (.[0].Rules | type) == "array"
  then {Rules: ([.[0].Rules[] | select(.ID != "expire-unconfirmed-uploads")] + .[1].Rules)}
  else error("저장한 만료 규칙이 없음") end' \
  "$BACKUP/lifecycle.before.json" docker/image-storage/lifecycle.json > "$BACKUP/lifecycle.after.json" \
  && jq . "$BACKUP/lifecycle.after.json"
```

적용하기 전에 다음을 본다.

- 새 규칙의 접두사가 `uploads/`다. 접두사가 빠지면 버킷의 모든 이미지가 지워진다.
- 기존 규칙이 모두 남아 있다. 저장한 설정에 이름이 같고 접두사가 `uploads/`가 아닌 규칙이 있었으면, 다른 용도의 규칙이 사라지는 것이므로 멈춘다.

```bash
SIZE="$(jq -r '.TransitionDefaultMinimumObjectSize // empty' "$BACKUP/lifecycle.before.json")"

[ -s "$BACKUP/lifecycle.after.json" ] \
  && aws s3api put-bucket-lifecycle-configuration --bucket "$BUCKET" \
    --lifecycle-configuration "file://$BACKUP/lifecycle.after.json" \
    ${SIZE:+"--transition-default-minimum-object-size=$SIZE"} \
  && aws s3api get-bucket-lifecycle-configuration --bucket "$BUCKET"
```

`SIZE`는 다른 저장 등급으로 옮기는 규칙이 쓰는 최소 크기다. 규칙 파일에 넣을 수 없는 값이라 옵션으로 그대로 넘긴다.

### 4. `uploads/`의 공개를 막는다

확정하지 않은 파일은 앱이 검사하지 않은 파일이다. 저장한 정책에서 누가 읽을 수 있는지 보고 방법을 정한다. 다른 경로의 공개 여부는 바꾸지 않는다.

- 버킷 정책이 없으면(`NoSuchBucketPolicy`) 바꿀 것이 없다. 계정 밖에 읽기를 허용한 정책이 없고, 업로드 주소로 올린 파일은 비공개다. 아래 확인만 한다.
- 정책의 모든 문장이 읽기를 최종 경로 세 개에만 허용하면 바꿀 것이 없다. 아래 확인만 한다.
- 그 밖에는 모두, 버킷을 소유한 계정 밖의 읽기를 거부하는 문장을 더한다. CloudFront나 모두(`"Principal": "*"`)에게 허용한 정책뿐 아니라 특정 외부 계정에만 허용한 정책도 여기에 든다. CloudFront, 로그인하지 않은 요청, 다른 AWS 계정이 모두 막힌다.

```json
{
  "Sid": "DenyOutsideReadOfUnconfirmedUploads",
  "Effect": "Deny",
  "Principal": "*",
  "Action": ["s3:GetObject", "s3:GetObjectVersion"],
  "Resource": "arn:aws:s3:::<운영 버킷 이름>/uploads/*",
  "Condition": { "StringNotEquals": { "aws:PrincipalAccount": "<버킷을 소유한 계정 ID>" } }
}
```

- 앱의 자격 증명이 버킷과 같은 계정인지 `aws sts get-caller-identity`로 먼저 확인한다. 다른 계정이거나 `Condition`을 빼면, 앱도 임시 파일을 읽지 못해 모든 확정이 실패한다.
- 지금 정책의 `Statement`에 이 문장만 더한 파일을 만들어 `aws s3api put-bucket-policy --bucket "$BUCKET" --policy file://...`로 적용한다.
- 이 문장은 실제 버킷에서 시험하지 않았다. 적용한 뒤 아래 "실제 버킷에서 확인하기"의 공개 차단 항목을 반드시 본다.

### 5. 앱의 권한을 확인한다

앱의 자격 증명에 다음 권한이 있어야 한다. 서명한 주소로 올리는 요청도 이 자격 증명의 권한으로 처리된다.

| 대상 | 권한 | 쓰는 곳 |
|---|---|---|
| `uploads/*` | `s3:PutObject` | 브라우저의 업로드 |
| `uploads/*` | `s3:GetObject` | 앞부분 검사, 복사의 원본 |
| `uploads/*` | `s3:DeleteObject` | 확정한 임시 파일 삭제 |
| `accommodationInfos/*`, `reviews/*`, `promotions/*` | `s3:PutObject`, `s3:DeleteObject` | 최종 파일의 복사와 삭제 |
| 버킷 | `s3:ListBucket` | 없는 파일을 404로 받기 |

- `s3:ListBucket`이 없으면 S3는 없는 파일에 403으로 답한다. 그러면 올리지 않고 확정한 요청이 409/`I011`이 아니라 500이 된다.
- 버킷의 기본 암호화가 `aws:kms`면 그 키의 `kms:GenerateDataKey`와 `kms:Decrypt`도 필요하다.

## 실제 버킷에서 확인하기

배포하기 전에, 발급과 확정 API가 들어간 버전의 로컬 앱을 실제 버킷에 연결해 한 번 확인한다. 로컬 앱의 `AWS_S3_ENDPOINT`를 비우고 운영과 같은 권한의 자격 증명을 쓴다. 시험용 숙소를 따로 만들고, 끝나면 붙인 사진을 지운다.

| 확인 | 기대 |
|---|---|
| `http://localhost:3000`의 브라우저에서 발급받은 주소로 올린다 | CORS 오류 없이 200 |
| 1바이트 큰 파일, 1바이트 작은 파일, 다른 `Content-Type`으로 올린다 | 모두 403 |
| 발급한 지 10분이 지난 주소로 올린다 | 403 |
| 올린 임시 파일을 CloudFront 주소와 S3 주소로 로그인 없이 연다 | 둘 다 403이나 404 |
| 같은 파일을 다른 AWS 계정의 자격 증명으로 읽는다. 정책에 적힌 외부 계정이 있으면 그 계정으로 한다 | 403 |
| 앱이 올린 임시 파일의 `aws s3api head-object` | `Expiration`에 규칙 `expire-unconfirmed-uploads`와 만료 예정일이 있음 |
| 올리지 않은 `upload_id`를 확정한다 | 409/`I011`. 500이면 `s3:ListBucket`이 없는 것 |
| 올린 파일을 확정한다 | 201이고 `image_url`에서 사진이 보임. `head-object`의 `ContentType`이 알린 형식과 같음 |
| 확정한 뒤 임시 파일을 조회한다 | 404 |
| 기존 이미지의 주소를 연다 | 설정을 바꾸기 전과 같음 |

### 30장 확정 시간을 잰다

확정은 파일마다 앞부분 읽기, 복사, 임시 파일 삭제를 차례로 부른다. 웹 서버는 60초 안에 응답이 없으면 끊으므로 가장 오래 걸리는 경우인 10MiB 30장의 시간을 잰다.

```bash
API=http://localhost:8080/api/v1
ACCOMMODATION_ID=<사진이 없는 시험용 숙소>
COOKIE="Cookie: SESSION_ID=<로그인한 호스트의 세션>"
JSON="Content-Type: application/json"

{ printf '\xff\xd8\xff'; head -c 10485757 /dev/zero; } > 10mib.jpg
jq -n '{files: [range(30) | {content_type: "image/jpeg", size: 10485760}]}' > issue.json

curl -fsS -H "$COOKIE" -H "$JSON" -d @issue.json \
  "$API/accommodations/$ACCOMMODATION_ID/images/uploads" > issued.json
jq -r '.data.uploads[].upload_url' issued.json | while IFS= read -r url; do
  curl -fsS -X PUT -H 'Content-Type: image/jpeg' --data-binary @10mib.jpg "$url"
done

jq '{upload_ids: [.data.uploads[].upload_id]}' issued.json > confirm.json
curl -sS -o confirmed.json -w '%{http_code} %{time_total}s\n' -H "$COOKIE" -H "$JSON" \
  -d @confirm.json "$API/accommodations/$ACCOMMODATION_ID/images"
```

- 201인 결과만 센다. 숙소의 사진 한도가 30장이라 다시 잴 때는 사진을 지우거나 다른 숙소를 쓴다. 세 번 재서 가장 긴 값을 본다.
- 앱과 S3 사이의 왕복 시간이 결과를 좌우한다. 어디에서 실행했는지 함께 적고, 운영 서버와 조건이 다르면 배포한 뒤 다시 잰다.
- 60초에 가까우면 배포하지 않고, 파일을 동시에 처리하도록 먼저 바꾼다.

## 배포 순서

1. 운영 버킷에 위 설정을 적용한다.
2. 실제 버킷을 쓰는 로컬 앱으로 위 항목과 확정 시간을 확인한다.
3. 백엔드를 배포한다. 이때부터 예전 프런트엔드의 사진 업로드는 415/`C011`로 실패한다.
4. 바로 이어서 프런트엔드를 배포한다.

되돌릴 때는 프런트엔드를 먼저, 백엔드를 나중에 되돌린다. 버킷 설정은 그대로 두어도 된다. 이미 확정한 이미지는 최종 경로와 주소의 형식이 같아 되돌린 뒤에도 보인다.
