# 배포 절차: Cloud Run + Supabase Free

- 갱신: 2026-12-01
- 기준: [인프라·기술 스택](05-infra-stack.md) 5절의 단계별 배포
- 상태: 저장소 준비(`Dockerfile`, `.github/workflows/deploy.yml`)와 계정 설정 절차. 이 문서만으로 배포 완료를 뜻하지 않는다.

비밀값(DB 비밀번호, JWT 서명 키)은 이 문서·저장소·GitHub 변수·채팅에 적지 않고 Secret Manager에만 둔다. 아래 `<...>`는 각자 값으로 바꾼다.

## 1. Supabase 프로젝트 (사람이 콘솔에서)

1. 새 프로젝트를 **Northeast Asia (Seoul)** 리전에 만든다. 기본 PostgreSQL은 17이며 마이그레이션은 PG 17에서 확인했다.
2. DB 비밀번호는 생성기로 만들고 3절의 Secret Manager에 바로 넣는다.
3. **Data API를 끄고 다시 켜지 않는다.** 앱은 백엔드를 거쳐서만 DB에 접근한다. Supabase는 `public` 테이블에 기본 권한을 주므로 Data API가 켜지면 테이블이 Supabase REST API로 노출될 수 있다.
4. Connect 화면의 **Session pooler** 값을 기록한다.
   - JDBC URL: `jdbc:postgresql://<pooler-host>:5432/postgres?sslmode=require`
   - 사용자: `postgres.<project-ref>`
   - Direct connection은 IPv6 전용이고, Transaction pooler(6543)는 pgJDBC의 서버 측 prepared statement와 충돌하므로 쓰지 않는다.

## 2. GCP 프로젝트와 API (사람이 결제 계정 연결 후 실행)

```sh
PROJECT_ID=<project-id>
REGION=asia-northeast3
GITHUB_REPO=Altair5869/petgyebu_backend_renewal
GITHUB_REPO_ID=1387008289  # gh api repos/$GITHUB_REPO --jq .id
gcloud config set project "$PROJECT_ID"

gcloud services enable run.googleapis.com artifactregistry.googleapis.com \
  secretmanager.googleapis.com iam.googleapis.com iamcredentials.googleapis.com \
  sts.googleapis.com cloudresourcemanager.googleapis.com
PROJECT_NUMBER=$(gcloud projects describe "$PROJECT_ID" --format='value(projectNumber)')

gcloud artifacts repositories create petgyebu --repository-format=docker --location="$REGION"
```

Artifact Registry 무료 저장량을 넘지 않도록 콘솔에서 정리 정책(최근 이미지 몇 개만 유지)을 둔다.

## 3. 서비스 계정과 비밀값

```sh
gcloud iam service-accounts create petgyebu-run     # Cloud Run 실행용
gcloud iam service-accounts create petgyebu-deploy  # GitHub Actions 배포용
RUN_SA=petgyebu-run@$PROJECT_ID.iam.gserviceaccount.com
DEPLOY_SA=petgyebu-deploy@$PROJECT_ID.iam.gserviceaccount.com

# 비밀값은 서울 리전에만 복제한다(user-managed). 지정하지 않으면 자동(전 세계) 복제로 만들어진다.
# 운영 JWT 키는 새로 만든다. 로컬 키를 재사용하지 않는다.
openssl rand -base64 32 | tr -d '\n' | gcloud secrets create petgyebu-jwt-secret --data-file=- \
  --replication-policy=user-managed --locations="$REGION"
# Supabase DB 비밀번호: 실행 후 붙여 넣고 Enter, Ctrl-D
gcloud secrets create petgyebu-db-password --data-file=- \
  --replication-policy=user-managed --locations="$REGION"

for s in petgyebu-jwt-secret petgyebu-db-password; do
  gcloud secrets add-iam-policy-binding "$s" \
    --member="serviceAccount:$RUN_SA" --role=roles/secretmanager.secretAccessor
done

# run.admin은 --allow-unauthenticated(서비스 IAM 정책 변경)에 필요하다.
gcloud projects add-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$DEPLOY_SA" --role=roles/run.admin
gcloud artifacts repositories add-iam-policy-binding petgyebu --location="$REGION" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/artifactregistry.writer
gcloud iam service-accounts add-iam-policy-binding "$RUN_SA" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser
```

## 4. GitHub Actions 인증 (Workload Identity Federation)

서비스 계정 키 파일을 만들지 않는다. 이 저장소의 `production` 환경 job만 배포 계정을 쓸 수 있게 제한한다. 저장소 이름은 재사용될 수 있으므로 저장소 ID로 묶는다.

```sh
gcloud iam workload-identity-pools create github --location=global
gcloud iam workload-identity-pools providers create-oidc github \
  --location=global --workload-identity-pool=github \
  --issuer-uri=https://token.actions.githubusercontent.com \
  --attribute-mapping=google.subject=assertion.sub,attribute.repository_id=assertion.repository_id,attribute.environment=assertion.environment \
  --attribute-condition="assertion.repository_id=='$GITHUB_REPO_ID' && assertion.environment=='production'"
gcloud iam service-accounts add-iam-policy-binding "$DEPLOY_SA" --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/github/attribute.repository_id/$GITHUB_REPO_ID"
```

## 5. GitHub `production` 환경 변수

저장소 Settings → Environments에 `production`을 만들고 배포 브랜치를 `main`과 `v*` 태그로 제한한다. 이 규칙은 태그가 어느 커밋에 붙었는지 보지 않으므로, Settings → Rules에서 `v*` 태그 생성을 저장소 관리자로 제한하고 태그는 `main` 커밋에만 붙인다. 아래는 모두 **Variables**(비밀이 아닌 값)다.

| 이름 | 값 |
| --- | --- |
| `GCP_PROJECT_ID` | `<project-id>` |
| `GCP_REGION` | `asia-northeast3` |
| `GCP_WIF_PROVIDER` | `projects/<project-number>/locations/global/workloadIdentityPools/github/providers/github` |
| `GCP_DEPLOY_SA` | `petgyebu-deploy@<project-id>.iam.gserviceaccount.com` |
| `GCP_RUNTIME_SA` | `petgyebu-run@<project-id>.iam.gserviceaccount.com` |
| `SPRING_DATASOURCE_URL` | 1절의 Session pooler JDBC URL |
| `SPRING_DATASOURCE_USERNAME` | `postgres.<project-ref>` |
| `PETGYEBU_KAKAO_APP_ID` | 카카오 앱 ID(공개 값) |
| `PETGYEBU_APPLE_CLIENT_ID` | Apple 클라이언트 ID = 앱 번들 ID `com.altair.petgyebu`(공개 값) |
| `PETGYEBU_GOOGLE_CLIENT_IDS` | 구글 클라이언트 ID 목록(공개 값). 여러 개면 쉼표를 `\,`로 적는다(예: `id1\,id2`). 배포 액션은 쉼표를 변수 구분자로 읽고, 값을 따옴표로 감싸면 따옴표까지 값에 들어간다 |

## 6. 배포와 확인

- `main`에서 `v*` 태그를 push하거나 Actions의 Deploy를 `main`에서 수동 실행한다. 워크플로는 테스트 → 이미지 빌드·push → Cloud Run 배포 순서다.
- 설정: 1 vCPU·1GiB, startup CPU boost, 최소 인스턴스 1·최대 2(콜드 스타트가 약 11초라 앱의 10초 시간 초과보다 길어 1개를 항상 켜 둔다. 대기 비용은 서울 Tier 2 기준 월 약 2만 5천 원), 인스턴스당 Hikari 풀 3, 연결 대기 시간 5초(`application.yaml`의 `connection-timeout`; 풀이 모두 사용 중이면 5초 뒤 공통 `500 INTERNAL_ERROR`). 새 리비전으로 넘어가는 동안에는 이전 리비전 인스턴스도 떠 있어 연결이 최대 12개까지 늘 수 있다. Supabase Free의 연결 한도와 `pg_dump` 같은 운영 연결을 합쳐 넘지 않게 한다. 앱이 시작할 때 Flyway가 스키마를 적용한다.
- 배포 뒤 서비스 URL(`https://petgyebu-backend-....run.app`)로 확인한다.
  - 토큰 없이 `GET /api/v1/home` → 401
  - 엉터리 credential로 `POST /api/v1/auth/login/kakao`·`google`·`apple` → 401 `SOCIAL_LOGIN_FAILED`(503이면 공급자 ID 설정 누락)
  - 앱 운영 빌드의 API 주소를 서비스 URL로 바꿔 로그인 → 펫 → 예산 → 홈을 확인한다.
- 되돌리기: Cloud Run 콘솔에서 이전 리비전으로 트래픽을 옮긴다. 마이그레이션이 추가된 배포는 이전 리비전과 스키마 호환을 먼저 확인한다.

## 6-1. Sign in with Apple 설정 (F-M01)

설정 값 4개(모두 Cloud Run 환경 변수·Secret이며 앱 시작 시 읽는다).

| 이름 | 성격 | 값 |
| --- | --- | --- |
| `PETGYEBU_APPLE_CLIENT_ID` | 공개 | 번들 ID `com.altair.petgyebu`. identity token의 `aud` 확인에 쓴다. 없으면 Apple 로그인은 `503 SOCIAL_LOGIN_UNAVAILABLE` |
| `PETGYEBU_APPLE_TEAM_ID` | 공개 | Apple Developer 팀 ID |
| `PETGYEBU_APPLE_KEY_ID` | 공개 | Sign in with Apple 키의 Key ID |
| `PETGYEBU_APPLE_PRIVATE_KEY` | **비밀** | `.p8` 파일 내용(PEM). Secret Manager에만 둔다 |

`PETGYEBU_APPLE_PRIVATE_KEY`에는 실제 줄바꿈이 있어야 한다. `\n` 이스케이프로 붙여 넣지 않고 `.p8` 파일에서 바로 만든다. PEM이 깨져 있으면 앱 시작이 실패하고, 값이 비어 있으면 앱은 뜨지만 Apple 사용자 탈퇴만 `503`이다.

```sh
# 3절의 다른 비밀과 같이 서울 단일 복제. 파일은 만든 뒤 저장소 밖 안전한 곳에만 보관한다.
gcloud secrets create petgyebu-apple-private-key --data-file=AuthKey_XXXX.p8 \
  --replication-policy=user-managed --locations="$REGION"
gcloud secrets add-iam-policy-binding petgyebu-apple-private-key \
  --member="serviceAccount:$RUN_SA" --role=roles/secretmanager.secretAccessor
```

### 승인 뒤 별도 작업 체크리스트 (아직 하지 않음)

Apple Developer Program 승인 전이라 아래는 모두 미완료다. 이 PR의 `deploy.yml`은 `PETGYEBU_APPLE_CLIENT_ID`만 넘기며, 존재하지 않는 Secret을 `secrets:`에 참조하면 배포가 실패하므로 나머지는 아래 4번에서 추가한다.

- [ ] 1. App ID `com.altair.petgyebu`에 Sign in with Apple capability를 켠다.
- [ ] 2. Sign in with Apple 키(`.p8`)를 만들고 Key ID·Team ID를 기록한다.
- [ ] 3. 위 명령으로 Secret Manager에 `petgyebu-apple-private-key`를 만들고, GitHub `production` 변수 `PETGYEBU_APPLE_CLIENT_ID`(`com.altair.petgyebu`)·`PETGYEBU_APPLE_TEAM_ID`·`PETGYEBU_APPLE_KEY_ID`를 추가한다.
- [ ] 4. `deploy.yml`에 `env_vars`(`PETGYEBU_APPLE_TEAM_ID`, `PETGYEBU_APPLE_KEY_ID`)와 `secrets`(`PETGYEBU_APPLE_PRIVATE_KEY=petgyebu-apple-private-key:latest`)를 추가하는 PR을 보내 배포한다.
- [ ] 5. 실제 기기에서 Apple 로그인 → 펫·예산 → 탈퇴(재인증)를 진행하고, 탈퇴 뒤 iPhone 설정 → Apple 계정 → 로그인 및 보안 → "Apple로 로그인" 목록에서 Petgyebu가 사라졌는지 확인한다.

## 6-2. 스토어 심사용 로그인 설정 (F-M01)

스토어 심사자가 소셜 계정 없이 들어올 수 있게 `POST /api/v1/auth/login/demo`를 둔다. `credential`이 비밀번호이며 맞으면 고정 사용자 `(DEMO, reviewer)`로 로그인한다. 앱 업데이트마다 다시 심사를 받으므로 경로는 계속 켜 둔다.

| 이름 | 성격 | 값 |
| --- | --- | --- |
| `PETGYEBU_DEMO_PASSWORD` | **비밀** | 24자 이상 무작위 값. 비어 있으면 `503 SOCIAL_LOGIN_UNAVAILABLE`(경로 꺼짐), 1~23자면 앱 시작이 실패한다 |

비밀번호는 사람이 정하지 않고 무작위로 만든다. `openssl rand -base64 24`는 32자를 만든다. 값은 파이프로 바로 Secret에 넣어 파일이나 화면에 남기지 않는다(3절의 다른 비밀과 같이 서울 단일 복제).

```sh
openssl rand -base64 24 | tr -d '\n' | gcloud secrets create petgyebu-demo-password --data-file=- \
  --replication-policy=user-managed --locations="$REGION"
gcloud secrets add-iam-policy-binding petgyebu-demo-password \
  --member="serviceAccount:$RUN_SA" --role=roles/secretmanager.secretAccessor
# 길이만 확인한다(32가 나와야 한다). 값은 찍지 않는다.
gcloud secrets versions access latest --secret=petgyebu-demo-password | wc -c
```

심사 메모에 붙일 값은 입력할 때 클립보드로 꺼낸다. 붙여 넣은 뒤 클립보드를 비운다.

```sh
gcloud secrets versions access latest --secret=petgyebu-demo-password | pbcopy
# 심사 메모에 붙여 넣은 뒤
pbcopy < /dev/null
```

**배포 반영.** `deploy.yml`의 `secrets:`에 `PETGYEBU_DEMO_PASSWORD=petgyebu-demo-password:latest`가 있다(2026-12-01 Secret 생성 뒤 추가). 존재하지 않는 Secret을 참조하면 배포가 실패하므로 새 환경에서는 Secret을 먼저 만든다.

**교체.** Secret에 새 버전을 추가하고(`openssl rand -base64 24 | tr -d '\n' | gcloud secrets versions add petgyebu-demo-password --data-file=-`) 다시 배포한다(`deploy.yml`이 `:latest`로 참조하므로 새 버전이 다음 배포 때 적용된다). 이미 로그인된 데모 세션은 리프레시 토큰이 끝날 때까지 이어진다. 데모 계정에는 실제 사용자 데이터가 없으므로 받아들인다. 새 비밀번호로 심사 메모도 고친다.

**끄기.** `deploy.yml`의 `secrets:`에서 항목을 빼는 것만으로는 꺼지지 않는다. 배포 액션(`google-github-actions/deploy-cloudrun` v3.0.1)의 `secrets_update_strategy` 기본값이 `merge`(이 저장소는 지정하지 않음, 액션의 `action.yml`로 확인)라 빠진 Secret 참조가 Cloud Run 서비스에 남기 때문이다. 둘 다 한다.

```sh
gcloud run services update petgyebu-backend --region="$REGION" --remove-secrets=PETGYEBU_DEMO_PASSWORD
```

그리고 `deploy.yml`의 항목도 빼서 다음 배포가 다시 붙이지 않게 한다. 환경 변수가 없으면 `503 SOCIAL_LOGIN_UNAVAILABLE`이다.

**심사 메모 예시.** 아래 `<심사용 비밀번호>`를 위 방법으로 꺼낸 값으로 바꿔 입력한다. 실제 값은 이 저장소·문서·앱 코드에 쓰지 않는다.

- App Store Connect → App Review Information → 메모: `로그인 화면 아래로 스크롤해 '심사용 로그인'을 누르고 비밀번호를 입력하세요. 비밀번호: <심사용 비밀번호>`
- Google Play Console 앱 액세스(메뉴 경로는 콘솔에서 확인 필요): `로그인 화면 아래로 스크롤해 '심사용 로그인'을 누르고 비밀번호를 입력하세요. 비밀번호: <심사용 비밀번호>`

두 심사자가 동시에 쓰면 먼저 로그인한 쪽이 로그아웃된다(한 활성 로그인 규칙). 데모 사용자가 탈퇴하면 다시 로그인할 때 새 사용자가 만들어진다.

## 6-3. 앱인토스 토스 로그인과 CORS 설정 (F-M01)

앱인토스 미니앱은 `POST /api/v1/auth/login/toss`로 로그인한다. `credential`은 미니앱이 받은 인가 코드이며 서버가 앱인토스 파트너 API(`/api-partner/v1/apps-in-toss/users/anon-key/exchange`)로 교환해 받은 `anonKey`를 `provider_user_id`로 쓴다. 이 호출에는 mTLS 인증서가 필요하다. 미니앱은 웹에서 이 API를 부르므로 CORS 허용 Origin도 필요하다.

| 이름 | 성격 | 값 |
| --- | --- | --- |
| `PETGYEBU_TOSS_MTLS_CERTIFICATE` | **비밀** | 콘솔이 발급한 mTLS 인증서 PEM(`-----BEGIN CERTIFICATE-----` ~ `-----END CERTIFICATE-----`) |
| `PETGYEBU_TOSS_MTLS_PRIVATE_KEY` | **비밀** | 같은 발급의 개인 키 PEM(`-----BEGIN PRIVATE KEY-----` ~ `-----END PRIVATE KEY-----`) |
| `PETGYEBU_CORS_ALLOWED_ORIGINS` | 공개 값(`vars`) | 쉼표로 구분한 허용 Origin 목록. 비어 있으면 CORS를 켜지 않는다 |

두 PEM이 모두 있어야 한다. 하나라도 비어 있으면 토스 로그인은 `503 SOCIAL_LOGIN_UNAVAILABLE`이며 앱은 정상 기동한다. PEM에 헤더·푸터가 없거나 내용이 깨져 있으면 앱 시작이 고정된 메시지(`Invalid Toss mTLS certificate or private key PEM`)로 실패한다. 이 메시지에는 인증서·키 내용이 들어가지 않는다. 토스가 인가 코드를 거부하면(`4011`) `401 SOCIAL_LOGIN_FAILED`, 그 밖의 교환 실패·장애는 `503 SOCIAL_LOGIN_UNAVAILABLE`이다. 토스 사용자의 탈퇴는 카카오·구글처럼 본문 없이 바로 삭제한다.

**1. 인증서 발급.** 앱인토스 콘솔에서 mTLS 인증서를 발급해 인증서와 개인 키를 파일로 받는다. 파일은 작업 뒤 바로 지우고 저장소·화면·로그에 값을 남기지 않는다.

**2. Secret 생성.** 값은 파일에서 `--data-file`로 바로 넣고 화면에 찍지 않는다(3절의 다른 비밀과 같이 서울 단일 복제). 아래 `<파일>`은 콘솔에서 받은 파일 경로다.

```sh
gcloud secrets create petgyebu-toss-mtls-certificate --data-file=<인증서 파일> \
  --replication-policy=user-managed --locations="$REGION"
gcloud secrets create petgyebu-toss-mtls-private-key --data-file=<개인 키 파일> \
  --replication-policy=user-managed --locations="$REGION"
for s in petgyebu-toss-mtls-certificate petgyebu-toss-mtls-private-key; do
  gcloud secrets add-iam-policy-binding "$s" \
    --member="serviceAccount:$RUN_SA" --role=roles/secretmanager.secretAccessor
done
# 값은 찍지 않고 첫 줄 머리글만 확인한다(각각 BEGIN ... 줄이 나와야 한다).
gcloud secrets versions access latest --secret=petgyebu-toss-mtls-certificate | head -c 27; echo
gcloud secrets versions access latest --secret=petgyebu-toss-mtls-private-key | head -c 27; echo
```

개인 키가 PKCS#1(`-----BEGIN RSA PRIVATE KEY-----`)이라 앱이 시작하지 않으면 PKCS#8로 바꿔 새 버전으로 올린다. 변환한 파일도 쓴 뒤 지운다.

```sh
openssl pkcs8 -topk8 -nocrypt -in <기존 키 파일> -out <변환한 키 파일>
gcloud secrets versions add petgyebu-toss-mtls-private-key --data-file=<변환한 키 파일>
```

**3. 배포 반영(사용자 확인 뒤).** `deploy.yml`의 `secrets:`에 `PETGYEBU_TOSS_MTLS_CERTIFICATE=petgyebu-toss-mtls-certificate:latest`와 `PETGYEBU_TOSS_MTLS_PRIVATE_KEY=petgyebu-toss-mtls-private-key:latest`를 추가한다. 존재하지 않는 Secret을 참조하면 배포가 실패하므로 Secret을 먼저 만들고, 항목 추가는 사용자가 확인한 뒤에만 한다. 2026-12-02 사용자 확인 뒤 Secret(v1, 인증서 `petgyebu-prod-1`, `CN=petgyebu`, 만료 2027-12-27)을 만들고 `deploy.yml`과 `PETGYEBU_CORS_ALLOWED_ORIGINS`(appName `petgyebu`)를 연결했다.

**4. CORS Origin.** GitHub `production` 환경 Variables에 `PETGYEBU_CORS_ALLOWED_ORIGINS`를 추가한다(비밀이 아니다). 값은 앱 이름(`<appName>`)으로 만든 두 Origin이며 `deploy.yml`의 `env_vars`에 연결하는 것도 3과 같이 사용자 확인 뒤에 한다.

```
https://<appName>.apps.tossmini.com,https://<appName>.private-apps.tossmini.com
```

위는 논리적인 값이다. 배포 액션의 `env_vars`는 쉼표를 변수 구분자로 읽으므로 GitHub Variables에는 쉼표를 `\,`로 이스케이프해 넣는다.

```
https://<appName>.apps.tossmini.com\,https://<appName>.private-apps.tossmini.com
```

Origin은 정확히 이 형태여야 한다. 끝에 `/`를 붙이지 않고, 경로를 넣지 않고, `*`는 절대 쓰지 않는다. 서버는 이 목록에 없는 Origin에는 CORS 헤더를 주지 않고, 허용 대상은 `/api/v1/**`, 메서드 `GET POST PUT PATCH DELETE OPTIONS`, 헤더 `Authorization Content-Type Idempotency-Key`이며 쿠키는 쓰지 않는다. 쉼표가 변수 구분자로 읽히므로 값에 `\,`를 쓰는 규칙은 `PETGYEBU_GOOGLE_CLIENT_IDS`와 같다. 서버는 `*`가 들어 있는 값이면 시작을 멈춘다(모든 Origin 허용을 막는 고정 메시지). 확인:

```sh
SERVICE_URL=$(gcloud run services describe petgyebu-backend --region="$REGION" --format='value(status.url)')
curl -si -X OPTIONS "$SERVICE_URL/api/v1/auth/login/toss" \
  -H "Origin: https://<appName>.apps.tossmini.com" \
  -H "Access-Control-Request-Method: POST" -H "Access-Control-Request-Headers: content-type" | head -n 10
```

**교체(만료 전).** 콘솔에서 새 인증서를 발급해 각 Secret에 새 버전을 추가하고(`gcloud secrets versions add petgyebu-toss-mtls-certificate --data-file=<새 인증서 파일>`, 개인 키도 같은 방식) 다시 배포한다. `deploy.yml`이 `:latest`로 참조하므로 새 버전은 다음 배포 때 적용된다. 인증서와 키는 반드시 같은 발급분으로 함께 올린다. 만료일을 달력에 적어 둔다.

**끄기.** Apple·데모와 같다. `deploy.yml`에서 항목을 빼는 것만으로는 꺼지지 않는다(`secrets_update_strategy`가 `merge`라 빠진 참조가 서비스에 남는다). 둘 다 한다.

```sh
gcloud run services update petgyebu-backend --region="$REGION" \
  --remove-secrets=PETGYEBU_TOSS_MTLS_CERTIFICATE,PETGYEBU_TOSS_MTLS_PRIVATE_KEY
```

그리고 `deploy.yml`의 두 항목도 빼서 다음 배포가 다시 붙이지 않게 한다. 값이 없으면 `503 SOCIAL_LOGIN_UNAVAILABLE`이다. CORS를 끄려면 같은 이유로 둘 다 한다. 환경 변수를 서비스에서 지우고, 워크플로 vars(`PETGYEBU_CORS_ALLOWED_ORIGINS`)에서도 빼서 다음 배포가 다시 붙이지 않게 한다.

```sh
gcloud run services update petgyebu-backend --region="$REGION" \
  --remove-env-vars=PETGYEBU_CORS_ALLOWED_ORIGINS
```

**확인하지 못한 것.** 실제 토스 서버와의 mTLS 핸드셰이크는 콘솔 발급 인증서로만 확인할 수 있어 인증서를 받은 뒤 처음 확인한다.

## 6-4. 사진 지출 인식 비밀값 (F-M10)

`POST /api/v1/expenses/photo-scan`은 Anthropic API 키(`PETGYEBU_ANTHROPIC_API_KEY`)로 사진을 읽는다. `deploy.yml`의 `secrets:`가 Secret Manager의 `petgyebu-anthropic-api-key`를 참조하므로, **이 Secret이 없으면 Cloud Run 배포가 실패한다.** 배포 전에 Secret을 만들고 실행 서비스 계정(`$RUN_SA`)에 접근 권한을 준다. 3절의 다른 비밀과 같이 서울 단일 복제로 만들고, 키 값은 화면·셸 기록·저장소에 남기지 않는다.

```sh
# Anthropic 콘솔에서 만든 API 키를 붙여 넣고 Enter. 입력은 화면에 보이지 않고, 끝의 줄바꿈은 값에 들어가지 않는다.
read -rs KEY && printf %s "$KEY" | gcloud secrets create petgyebu-anthropic-api-key --data-file=- \
  --replication-policy=user-managed --locations="$REGION"; unset KEY
gcloud secrets add-iam-policy-binding petgyebu-anthropic-api-key \
  --member="serviceAccount:$RUN_SA" --role=roles/secretmanager.secretAccessor
```

아직 Anthropic 키가 없다면 비어 있는 값으로 Secret을 먼저 만들어 배포가 막히지 않게 한다. Secret Manager는 빈 값을 저장하지 못하므로 공백 한 칸을 넣는다. 앱이 읽을 때 공백을 잘라 빈 값으로 처리하므로 앱은 정상 기동하고 photo-scan만 `503 PHOTO_SCAN_UNAVAILABLE`이다. 접근 권한 부여(`add-iam-policy-binding`)는 위와 같이 한다.

```sh
printf ' ' | gcloud secrets create petgyebu-anthropic-api-key --data-file=- \
  --replication-policy=user-managed --locations="$REGION"
```

나중에 실제 키가 생기면 새 버전을 추가한다. 배포가 최신 버전을 읽으므로 Cloud Run을 새 리비전으로 다시 배포해야 반영된다.

```sh
read -rs KEY && printf %s "$KEY" | gcloud secrets versions add petgyebu-anthropic-api-key --data-file=-; unset KEY
```

키 값이 비어 있으면 앱은 정상 기동하고 photo-scan만 `503 PHOTO_SCAN_UNAVAILABLE`이다. `PETGYEBU_PHOTO_SCAN_DAILY_LIMIT`이 0 이하이면 기본값 30으로 돌아가며, 이 값으로 기능을 끌 수는 없다. 하루 한도(기본 30회)와 모델(기본 `claude-haiku-5-5`)은 `PETGYEBU_PHOTO_SCAN_DAILY_LIMIT`, `PETGYEBU_PHOTO_SCAN_MODEL`로 바꾼다. 사진은 Anthropic(미국)으로 전송되며 서버에는 저장하지 않고 호출 횟수만 센다.

## 7. 백업

Supabase Free의 백업에 기대지 않는다. 7일 동안 활동이 없으면 프로젝트가 일시정지되므로 출시 전 대기 기간에는 대시보드에서 상태를 확인한다. 운영 DB를 주기적으로 받아 안전한 곳에 보관한다(PG 17 클라이언트 필요).

```sh
pg_dump "postgresql://postgres.<project-ref>@<pooler-host>:5432/postgres?sslmode=require" \
  --format=custom --no-owner --file="petgyebu-$(date +%Y%m%d).dump"
```

비밀번호는 실행할 때 입력하고 덤프 파일은 저장소에 넣지 않는다. 덤프에는 개인정보가 있으므로 보관 기간을 개인정보처리방침과 맞춘다.
