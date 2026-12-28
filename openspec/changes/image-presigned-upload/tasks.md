# Tasks

번호 그룹 하나가 PR 하나다. 모두 이 저장소의 작업이다. 명세 요구사항은 제목으로, 설계 결정은 번호로 가리킨다.

## 1. 이미지 저장소의 서명·검사·복사와 테스트용 저장소

API는 아직 바꾸지 않는다.

- [x] 1.1 RustFS 1.1.0을 띄우는 테스트 컨테이너를 만들고, 버킷에 CORS와 만료 규칙의 JSON을 적용한다(design 9, 10). 검증: 두 설정이 저장되고, `uploads/`의 파일 정보에 만료 예정일이 나오며, 허용한 출처의 CORS 사전 요청이 통과함
- [x] 1.2 `S3StorageClient`에 업로드 주소 서명, 앞부분 읽기, ETag 조건 복사를 실패 테스트부터 더한다(design 3, 5). 검증: "업로드 주소는 알린 형식과 크기의 파일만 10분 동안 받는다"의 세 시나리오를 RustFS에서 통과(만료는 짧은 시간으로 서명해 확인), 없는 파일과 검사 뒤 바뀐 파일을 구분된 결과로 돌려줌, 복사한 파일에 `Content-Type` 말고 올린 쪽의 메타데이터가 남지 않음
- [x] 1.3 `core.domain.image`에 발급과 확정의 공통 흐름을 실패 테스트부터 더하고 `I011`을 만든다(design 2~8). 검증: 임시 키가 대상과 `upload_id`로 정해짐, 한 파일이 틀리면 하나도 복사하지 않음, 복사하다 실패하면 먼저 복사한 파일을 지움, 임시 파일 삭제가 실패해도 확정은 성공함, 쓰기가 꺼져 있으면 발급과 확정을 모두 거절함
- [x] 1.4 로컬 compose에 RustFS와 초기화 컨테이너를 더하고, 로컬 프로필에서 저장소 주소를 바꿀 수 있게 한다(design 9). 최종 경로는 익명으로 읽히고 `uploads/`는 읽히지 않게 한다. 검증: `docker compose up` 뒤 버킷과 설정이 있고 다시 실행해도 실패하지 않음, 최종 경로의 파일은 200, `uploads/`의 파일은 403이나 404임, 저장소 주소를 비우면 지금처럼 실제 S3를 가리킴
- [x] 1.5 운영 버킷 설정과 확인 절차를 `docs/operations/`에 적는다(design 10, Migration Plan). 검증: 지금 설정을 먼저 조회해 합치는 순서, 앱 권한, `uploads/` 공개 차단, 실제 버킷에서 확인할 항목과 30장 확정 시간의 측정 방법이 있음
- [x] 1.6 전체 빌드를 확인한다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## 2. 이벤트 이미지의 업로드 주소와 확정

- [x] 2.1 이벤트의 발급 API를 실패 테스트부터 더한다. 대상은 "파일마다 업로드 주소를 발급한다", "받을 수 없는 파일에는 주소를 발급하지 않는다", "활성 ADMIN만 이벤트를 관리한다"다. 같은 작업에서 REST Docs 테스트와 `coupon.adoc`을 맞춘다. 검증: 이벤트에 해당하는 시나리오와 `ApiDocumentationCoverageTest` 통과
- [x] 2.2 이벤트의 이미지 API를 확정으로 바꾼다. 실패 테스트의 대상은 "이벤트 이미지는 한 장이고 새로 올리면 바뀐다", "관리자는 모든 이벤트를 조회한다"의 없는 이벤트 시나리오, "확정은 올라온 파일을 검사한다", "확정 API는 파일을 직접 받지 않는다"다. 같은 작업에서 REST Docs와 `docs/api/coupons.md`를 맞춘다. 검증: 이벤트에 해당하는 시나리오를 RustFS에서 통과, 이벤트의 이미지 변경을 DB가 커밋 직전에 거절하면 이미지가 그대로고 최종 파일이 지워짐을 실제 MySQL에서 확인
- [x] 2.3 "삭제와 겹친 요청은 먼저 처리된 쪽을 따른다"의 "이미지 업로드와 겹친다" 시나리오를 실제 MySQL의 행 잠금으로 확인한다. 검증: 확정이 먼저인 경우와 삭제가 먼저인 경우를 각각 만들어 최종 경로에 파일이 없음을 RustFS에서 확인
- [x] 2.4 전체 빌드를 확인한다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## 3. 숙소와 리뷰 이미지의 전환과 multipart 제거

- [x] 3.1 숙소의 발급 API를 더하고 이미지 API를 확정으로 바꾼다. 실패 테스트는 `image-upload` 명세의 숙소 시나리오로 쓴다. 같은 작업에서 REST Docs와 `accommodation.adoc`을 맞춘다. 검증: 숙소 시나리오 통과, 대표 사진·이력·상세 캐시·검색 갱신의 기존 테스트가 확정에서도 통과
- [x] 3.2 리뷰의 발급 API를 더하고 이미지 API를 확정으로 바꾼다. 실패 테스트는 `image-upload` 명세의 리뷰 시나리오로 쓴다. 같은 작업에서 REST Docs, `review.adoc`, `docs/api/reviews.md`를 맞춘다. 검증: 리뷰 시나리오 통과. 동시에 온 두 확정은 실제 MySQL의 행 잠금으로 확인함
- [x] 3.3 쓰지 않게 된 multipart 코드와 설정을 지운다(design 8). 대상은 `S3ImageUploader`와 `S3StorageClient`의 업로드, `ImageFileValidator`의 파일 입력, `spring.servlet.multipart` 한도, 예외 처리기, 웹 서버의 21MiB 예외다. 검증: 확정 API 세 개의 multipart 요청이 415/`C011`, `OciDeploymentContractTest`와 공통 오류 문서 테스트 통과, `MultipartFile`을 쓰는 운영 코드가 없음
- [ ] 3.4 `docs/api/conventions.md`의 이미지 업로드 절과 크기 한도 설명, `index.adoc`, `docs/architecture/code-structure.md`를 세 단계의 업로드로 고친다. 검증: 세 문서에 multipart 업로드와 21MiB 설명이 남아 있지 않음
- [ ] 3.5 로컬에서 앱과 RustFS를 띄우고 `http://localhost:3000` 출처의 브라우저에서 발급, 업로드, 확정을 확인한다. 검증: CORS 오류 없이 사진이 붙고, 확정한 이미지 주소에서 사진이 보임
- [ ] 3.6 전체 빌드를 확인한다. 검증: `./gradlew spotlessApply` 뒤 `./gradlew build` 통과

## Workflow follow-up

- PR마다 push 전에 Codex 리뷰를, PR을 연 뒤 Claude 리뷰를 거친다.
- 3번 PR의 리뷰 수정이 끝나면 구현이 명세와 맞는지 검증(verify)한 뒤, 머지 전에 그 PR에서 이 변경을 아카이브한다.
- 운영 배포를 다시 켜기 전에 사용자가 운영 버킷에 설정을 적용하고, 실제 버킷에서 1.5의 확인 절차를 거친다.
- airbob-front의 전환은 그 저장소에서 따로 진행하고, 새 백엔드가 운영에 나간 뒤에 머지한다.
