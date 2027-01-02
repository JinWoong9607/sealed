# BE / FE 분리 운영 가이드 (모노레포 + Git Worktree)

단일 저장소(`sealed`)의 계약·이력을 유지하면서 **백엔드(`sealed-be`)**와 **프론트엔드(`sealed-fe`)**를 독립된 작업 디렉터리·프로세스·배포 단위로 운영하기 위한 기준 문서다.

---

## 1. 워크트리 구조

| 디렉터리 | 담당 영역 | 기본 브랜치 흐름 |
| --- | --- | --- |
| `sealed` | 루트 기준 저장소 (`main`) | 기준 브랜치 동기화 |
| `../sealed-be` | 백엔드 (`gateway`, `auth-service`, `sealed-service`, `notification-service`, `common-core`, Docker 인프라) | `feat/m5-chat-hardening` 등 BE 브랜치 |
| `../sealed-fe` | 프론트엔드 (`frontend/` Vite React SPA / PWA) | `feat/m5-chat-web`, `feat/frontend-foundation` 등 FE 브랜치 |

- **작업 경계**: BE 세션은 `../sealed-be`에서만 백엔드·인프라·공통 계약을 수정하고, FE 세션은 `../sealed-fe/frontend`에서만 UI·클라이언트 코드를 수정해 서로의 미커밋 작업과 빌드 산출물이 섞이지 않게 한다.

---

## 2. 로컬 분리 실행 절차

### A. 백엔드 (`../sealed-be`)

1. `.env.example`을 참고해 로컬 `.env`에 `POSTGRES_USER`, `POSTGRES_PASSWORD`를 설정한다(`.env`, 실제 키, `application-local.yaml` 커밋 금지).
2. 인프라 기동:
   ```powershell
   cd ..\sealed-be
   docker compose up -d
   ```
3. 4개 서비스 실행(각 터미널에 `DB_USERNAME`, `DB_PASSWORD`, `auth-service`에는 `JWT_PRIVATE_KEY`·`JWT_PUBLIC_KEY` 설정, 결제 테스트 시 `PAYMENT_AMOUNT` 설정):
   ```powershell
   .\gradlew.bat :auth-service:bootRun --args='--spring.profiles.active=demo'
   .\gradlew.bat :sealed-service:bootRun
   .\gradlew.bat :notification-service:bootRun
   .\gradlew.bat :gateway:bootRun
   ```

### B. 프론트엔드 (`../sealed-fe/frontend`)

- **모드 1 — Vite 프록시(동일 출처, 로컬 기본)**
  ```powershell
  cd ..\sealed-fe\frontend
  npm install
  npm run dev
  ```
  - `http://localhost:5173` 접속 시 Vite가 `/api/*` 및 `/ws/chat`을 `http://localhost:8080`(Gateway)로 프록시한다.
- **모드 2 — 분리 출처 직접 호출(운영 분리 배포 검증용)**
  ```powershell
  cd ..\sealed-fe\frontend
  $env:VITE_API_BASE_URL = "http://localhost:8080"
  npm run dev
  ```
  - 브라우저가 `Origin: http://localhost:5173`으로 Gateway(`8080`)에 직접 HTTP/CORS 요청 및 WebSocket 업그레이드를 보낸다.

---

## 3. 분리 배포 환경변수 및 CORS / WS 계약

FE를 별도 도메인(예: `https://app.example.com`)에 호스팅하고 BE Gateway를 `https://api.example.com`으로 분리 운영할 때 필요한 최소 환경변수다.

| 대상 | 환경변수 | 로컬 기본값 | 분리 배포 예시 |
| --- | --- | --- | --- |
| **FE (Vite 빌드 시점)** | `VITE_API_BASE_URL` | `""` (동일 출처/프록시) | `https://api.example.com` |
| **BE `gateway`** | `GATEWAY_CORS_ALLOWED_ORIGINS` | `http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173,http://localhost:4173,http://127.0.0.1:4173` | `https://app.example.com` |
| **BE `sealed-service`** | `CHAT_WS_ALLOWED_ORIGINS` | `http://localhost:3000,http://127.0.0.1:3000,http://localhost:5173,http://127.0.0.1:5173,http://localhost:4173,http://127.0.0.1:4173` | `https://app.example.com` |
| **BE `gateway`** | `AUTH_URI` / `SEALED_URI` / `SEALED_WS_URI` / `NOTIFICATION_URI` / `JWKS_URI` | `http://localhost:8082` 등 | 내부 서비스 주소 |

### Gateway HTTP CORS 정책 (`GatewaySecurity`)
- **허용 메서드**: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`
- **허용 요청 헤더**: `Authorization`, `Content-Type`, `Idempotency-Key`, `Admission-Token`, `X-Request-Id`
- **노출 응답 헤더**: `X-Request-Id`
- **자격증명(`Access-Control-Allow-Credentials`)**: `false` (쿠키 대신 메모리 보관 Bearer JWT 사용)
- **비허용 Origin**: 프리플라이트(`OPTIONS`)와 실제 요청 모두 `403 Forbidden`으로 차단하며 `Access-Control-Allow-Origin`을 반환하지 않는다. `Origin` 없는 비-CORS `OPTIONS` 요청은 기존대로 `401 Unauthorized`로 보호된다.
