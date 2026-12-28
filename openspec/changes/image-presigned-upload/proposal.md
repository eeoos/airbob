# Proposal

## Why

숙소, 리뷰, 쿠폰 이벤트의 이미지는 브라우저에서 웹 서버와 앱을 거쳐 이미지 저장소로 간다. 이 구조에는 두 가지 문제가 있다.

- 요청 하나가 20MiB까지라 10MiB 사진은 한 번에 한 장만 올릴 수 있다. 그런데 airbob-front는 고른 사진을 한 요청에 모두 담으므로, 한 장씩은 허용되는 사진도 여러 장을 고르면 413으로 거절된다.
- 앱은 파일을 받아 저장소로 다시 보내는 동안 요청 스레드와 네트워크를 쓴다. 사진이 크거나 회선이 느릴수록 오래 붙잡는다.

브라우저가 저장소에 직접 올리면 요청 전체의 크기 한도가 없어지고, 앱은 권한과 파일을 확인하는 일만 맡는다. 이벤트의 관리자 화면은 아직 없으므로, 지금 바꾸면 이벤트 이미지 업로드를 두 번 만들지 않아도 된다.

## What Changes

이미지를 올리는 방법이 요청 한 번에서 세 단계로 바뀐다.

1. 앱에 파일마다 형식과 크기를 알리고 업로드 주소를 받는다.
2. 받은 주소로 파일을 이미지 저장소에 직접 올린다.
3. 앱에 확정을 요청한다. 앱이 올라온 파일을 검사해 숙소, 리뷰, 이벤트에 붙인다.

| 대상 | 업로드 주소 발급(새로 생김) | 확정(기존 경로, 본문이 JSON으로 바뀜) |
|---|---|---|
| 숙소 | `POST /api/v1/accommodations/{accommodationId}/images/uploads` | `POST /api/v1/accommodations/{accommodationId}/images` |
| 리뷰 | `POST /api/v1/reviews/{reviewId}/images/uploads` | `POST /api/v1/reviews/{reviewId}/images` |
| 이벤트 | `POST /api/v1/admin/promotions/{promotionId}/image/uploads` | `POST /api/v1/admin/promotions/{promotionId}/image` |

- **BREAKING**: 확정 경로 세 개는 `multipart/form-data`를 더 받지 않고 415/`C011`로 거절한다. 성공 응답의 상태 코드와 모양은 그대로다.
- 형식(JPEG, PNG), 파일당 10MiB, 숙소 30장, 리뷰 10장, 이벤트 1장의 한도는 그대로다. 요청 전체 20MiB 한도는 없어진다.
- 올린 파일이 없거나 확정할 수 없으면 새 오류 409/`I011`로 답한다.
- 확정하지 않은 파일은 공개되지 않고, 이미지 저장소의 만료 규칙으로 저절로 지워진다.

### 제외하는 범위

모두 2026-12-28 사용자 결정이다.

- 최종 경로에 남은 파일의 정리. 커밋 뒤 삭제에 실패한 파일, 커밋됐는지 알 수 없어 남긴 파일, 지운 숙소의 사진이 해당하며 지금처럼 남는다.
- 이미지의 크기 조정, 형식 변환, 위치 정보 같은 메타데이터 제거.
- 10MiB보다 큰 파일과 나눠 올리기(multipart upload).
- 회원 프로필 이미지의 업로드. 지금도 업로드 API가 없고 가입할 때 주소만 받는다.
- 사용자별 업로드 횟수와 용량의 제한. 지금도 없다.
- airbob-front의 구현. 그 저장소에서 따로 진행한다.

## Capabilities

### New Capabilities

- `image-upload`: 숙소, 리뷰, 이벤트 이미지에 공통인 업로드 주소 발급, 직접 업로드, 확정의 조건과 거절. 숙소와 리뷰에 사진이 붙는 결과도 다룬다.

### Modified Capabilities

- `promotion-management`: 이벤트 이미지를 multipart 대신 업로드 주소와 확정으로 올리게 바꾸고, ADMIN 권한과 없는 이벤트의 처리에 업로드 주소 발급을 넣는다. 삭제와 겹쳤을 때 남지 않는 파일은 최종 경로의 파일로 한정한다.

## Impact

**API**

- 바뀜(호환되지 않음): 이미지 확정 경로 세 개의 요청 본문
- 새로 생김: 업로드 주소 발급 API 세 개, 오류 코드 `I011`
- 그대로: 이미지 삭제 API, 성공 응답, 조회 응답의 이미지 주소

**airbob-front (`../airbob-front`, `5c0f2b0` 기준으로 확인)**

- 숙소 편집(`src/features/accommodations/listing-editor/api/listingEditorApiFactory.ts`)과 리뷰(`src/features/reviews/api/reviewApi.ts`)가 multipart로 올리고 있어 새 백엔드에서는 415를 받는다. 두 곳을 세 단계로 바꿔야 한다.
- 공통 HTTP 코드(`src/platform/http/clientCore.ts`, `request.ts`)의 multipart 전송과 진행률 처리는 저장소에 직접 올리는 쪽으로 옮겨야 한다.
- 이벤트 이미지를 올리는 화면은 아직 없다.
- **프런트는 머지하면 바로 배포되고 백엔드 배포는 멈춰 있다.** 새 백엔드가 운영에 나가기 전에 프런트를 머지하면 운영의 사진 업로드가 깨진다.

**코드와 문서**

- `clients:client-aws-s3`, `core.domain.image`, 세 도메인의 이미지 서비스와 Controller, `ErrorType`, multipart 설정과 예외 처리
- 웹 서버 설정(`docker/nginx/conf.d/default.conf`)의 이미지 업로드용 21MiB 예외
- 문서: `docs/api/conventions.md`, `reviews.md`, `coupons.md`, REST Docs(`accommodation.adoc`, `review.adoc`, `coupon.adoc`, `index.adoc`), `docs/architecture/code-structure.md`

**이미지 저장소와 테스트 환경**

- 운영 버킷에 CORS, 만료 규칙, 앱과 CloudFront의 권한 설정이 필요하다. 이 버킷은 저장소의 Terraform이 관리하지 않으므로 사용자가 직접 적용한다.
- 통합 테스트와 로컬 compose에 S3 호환 저장소인 RustFS를 더한다.
- MySQL 스키마, Redis, Kafka는 바뀌지 않는다.
