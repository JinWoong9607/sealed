# Sealed

지정한 시각까지 본문을 잠그는 **예약 공개 선물 MSA 백엔드** 프로젝트다. 단순 CRUD를 넘어 분산 환경에서의 **무상태 인증 경계, 시간 기반 TOCTOU 방어, 트랜잭셔널 Outbox 비동기 릴레이, 이중 멱등 알림 소비, 3단 멱등 결제·환불, Redis Lua 대기열, 경량 PLG 관측성**을 TDD와 k6 실측으로 검증해 구현했다.

- **Backend**: Java 17, Spring Boot 4.1, Spring Cloud Gateway (WebFlux), JPA/JDBC, Flyway
- **Data & Messaging**: PostgreSQL 17, Redis 8 (Lua), Redpanda (Kafka 호환)
- **Frontend Demo**: React 19, TypeScript, Vite, React Router (Bulletproof React)
- **Observability & Load Test**: Micrometer + Prometheus, Loki + Promtail, Grafana, k6, Testcontainers

---

## 아키텍처

```mermaid
flowchart LR
    FE["frontend (:5173)<br/>Bulletproof React SPA<br/>JWT 메모리 · 멱등키 · 폴링/복구"]
    GW["gateway (:8080)<br/>WebFlux · JWKS 검증<br/>X-Request-Id 생성/전파"]
    AUTH["auth-service (:8082)<br/>RS256 발급 · JWKS<br/>@Profile('demo') 로그인"]
    SEALED["sealed-service (:8081)<br/>선물 · Lua 대기열 · 결제/환불<br/>공개 스케줄러 · Outbox 릴레이"]
    NOTI["notification-service (:8083)<br/>이중 멱등 소비 · DLT<br/>인앱 알림 API"]

    PG[("PostgreSQL 17 (:5432)<br/>auth_db / sealed_db / notify_db")]
    REDIS[("Redis 8 (:6379)<br/>payment-queue.lua")]
    KAFKA[("Redpanda (:19092)<br/>sealed-events / -dlt")]

    PROM["Prometheus (:9090)<br/>/actuator/prometheus"]
    LOKI["Promtail → Loki (:3100)<br/>traceId 로그 수집"]
    GRAF["Grafana (:3000)<br/>HikariCP · HTTP · JVM"]

    FE -- "/api/*" --> GW
    GW -- "/api/auth/demo-*" --> AUTH
    GW -- "/api/sealeds/**" --> SEALED
    GW -- "/api/notifications/**" --> NOTI
    GW -. "JWKS" .-> AUTH
    SEALED -. "JWKS 이중 검증" .-> AUTH
    NOTI -. "JWKS 이중 검증" .-> AUTH

    AUTH --> PG
    SEALED --> PG
    SEALED --> REDIS
    SEALED -- "Outbox + X-Request-Id" --> KAFKA
    KAFKA -- "traceId MDC 전파" --> NOTI
    NOTI --> PG

    PROM -. "scrape" .-> GW
    PROM -. "scrape" .-> AUTH
    PROM -. "scrape" .-> SEALED
    PROM -. "scrape" .-> NOTI
    GRAF --> PROM
    GRAF --> LOKI
```

### 모듈 구성

| 모듈 / 디렉터리 | 포트 | 역할 |
| --- | :---: | --- |
| `gateway` | `8080` | 단일 진입점, RS256 JWKS 검증, `X-Request-Id` 생성·정규화·전파, 데모 로그인 경로만 제한 허용 |
| `auth-service` | `8082` | RS256 JWT 발급(`TokenIssuer`), `/.well-known/jwks.json` 공개, `demo` 프로필 화이트리스트 로그인 |
| `sealed-service` | `8081` | 선물 예약·조회·취소, Redis Lua 대기열 + DB 입장권, 3단 멱등 결제·보상 환불, 공개 스케줄러, Outbox 비동기 릴레이 |
| `notification-service` | `8083` | `sealed-events` 이중 멱등 소비, DLT 격리, 인앱 알림 목록·미확인 건수·읽음 API |
| `common-core` | — | 공통 `AccessTokens`/JWKS 검증, `ApiSecurity`, `RequestTrace`/`X-Request-Id` MDC 필터, Problem Details 오류 규약 |
| `frontend` | `5173` | Bulletproof React 기반 시연 클라이언트(데모 로그인, 선물 생성/상세/타임라인, 대기열 폴링, 결제 `UNKNOWN` 복구, 취소·환불, 알림) |
| `infra/monitoring` | `3000`/`9090`/`3100` | 분리된 `compose.monitoring.yml` 기반 Prometheus + Loki + Promtail + Grafana 자동 프로비저닝 |

---

## 핵심 기술 결정

상세 근거와 실험 이력은 [docs/decisions.md](docs/decisions.md), 코드베이스 단계별 해설은 [docs/study-roadmap.md](docs/study-roadmap.md)에 기록했다.

| 영역 | 핵심 결정 및 설계 |
| --- | --- |
| **무상태 인증 경계** | Gateway + 각 API 서비스에서 RS256 JWKS 이중 검증. 위조/누락(`401 UNAUTHORIZED`)과 JWKS 장애(`503 JWKS_UNAVAILABLE`)를 분리하고, 캐시된 유효 키로는 장애 중에도 요청을 처리한다. 데모 로그인은 `@Profile("demo")` 화이트리스트(`sender`/`recipient`)로만 격리했다. |
| **시간 기반 공개 & TOCTOU 방어** | 공개 여부는 DB `clock_timestamp()` 단일 기준으로 판정한다. 상세 조회는 `FOR SHARE` 잠금 후 fresh snapshot을 재조회해 취소 커밋 직전 본문 누출을 차단하며, 선물 본문·SQL 바인드 값·토큰은 로그에 출력하지 않는다. |
| **트랜잭셔널 Outbox 비동기 릴레이** | 짧은 선점 TX(`claim_token` + `lease_until` + `SKIP LOCKED`)로 DB 잠금을 분리하고 제한된 비동기 전송과 일시/영구 오류 격리(`QUARANTINED`), 전용 스케줄러 풀 분리를 적용했다. |
| **이중 멱등 알림 소비** | `processed_event(consumer, event_id)`와 `notifications(recipient_id, gift_id, notification_type)` 이중 UNIQUE 제약으로 재발행·중복 소비를 차단하고, 손상 페이로드·재시도 소진 건은 `sealed-events-dlt`로 격리한다. |
| **3단 멱등 결제 & 보상 환불** | `WHERE status <> 'FAILED'` 부분 유일 인덱스와 요청 지문(SHA-256) 멱등키로 중복 결제를 방지한다. PG 호출은 DB TX 밖에서 수행해 `UNKNOWN`/응답 유실 시 영수증 재조회로 복구하며, 독립 스레드 `RefundWorker`가 `REFUND_PENDING → REFUNDED`를 보상 처리한다. |
| **Redis Lua 대기열 + DB 입장권** | Redis Lua로 원자적 진입·승급·이탈을 처리하되 발급된 입장권은 PostgreSQL `payment_admissions`에 분리 저장해 Redis 장애 시에도 기입장자 결제를 보장한다. 동시 등록 경합은 `ON CONFLICT DO NOTHING`으로 해소했고, 대기 중 폴링은 Redis `owners` 해시 + 단일 Lua `poll`로 DB 조회를 생략한다. |
| **경량 PLG 관측성 & `traceId` 추적** | 로컬 단일 호스트 메모리 부담이 큰 ELK 대신 Prometheus + Loki + Promtail + Grafana를 별도 `compose.monitoring.yml`로 분리했다. `X-Request-Id`를 Gateway → Servlet MDC → Outbox(`V15`) → Kafka 헤더 → `notification-service` MDC까지 일관 전파한다. |
| **React 데모 SPA (`frontend/`)** | Bulletproof React 단방향 계층으로 구성했다. JWT와 `Admission-Token`은 Web Storage 없이 메모리에만 보관하며, `Idempotency-Key` 재사용·`UNKNOWN` 제한 재조회·가짜 순번 없는 `rank` 폴링·`429`/`503`/`403`/`409` 상태별 복구를 시연한다. |

---

## 성능 실측 및 M4 튜닝 결과 (k6)

모든 성능 설정값은 추측 대신 동일 환경(Windows JDK 17, k6 v2.4.0, WSL2 Docker PG 17·Redis 8·Redpanda v24.2.7)에서 기준선과 후보안을 통제 비교해 결정했다.

### M4 튜닝 항목 정의

| 코드 | 대상 | 변경 내용 | 해결하려는 병목 |
| :---: | --- | --- | --- |
| **A1** | HikariCP 커넥션 풀 | `maximum-pool-size` `10 → 20` | 60 VU 동시 결제·대기열 폴링 시 기본 풀(10) 포화로 인한 대기 지연 해소 |
| **A2** | 대기열 폴링 경로 | Redis `owners` 해시 + 단일 Lua `poll` 도입 | 대기(`WAITING`) 중 `GET /payment-queue`마다 발생하던 PostgreSQL 소유자 조회(`1회 → 0회`) 제거 |
| **B1** | 보상 환불 워커 | `payment.refund.interval-ms` `5000ms → 1000ms` | 10% 취소 부하가 초당 20건 처리 상한을 넘겨 `REFUND_PENDING`이 누적되던 문제 해소(초당 100건 상한) |
| **C1** | 대기열 백프레셔 검증 | `capacity=50`에 `80 VU` 스파이크 부하 인가 | 정원 초과 상황에서 `429 QUEUE_FULL` 거절 및 정합성(중복·누수 0건) 유지 여부 검증 |

### M4 60 VU 비교 (`slots=16, capacity=200`, 30초 연속 부하 · 종료 6.5초 후 드레인 집계)

| 지표 | 기준선 (`pool=10, refund=5000ms`) | A1+B1 (`pool=20, refund=1000ms`) | **A1+A2+B1 (최종 적용)** | 변화 |
| --- | ---: | ---: | ---: | --- |
| 완료 결제 TPS | `224.9` | `254.1` | **`268.8`** | **+19.5%** (기준선 대비) |
| `queue_poll` 중앙값 / p95 | `16.4 / 44.9 ms` | `13.0 / 36.4 ms` | **`7.3 / 28.5 ms`** | **-55% / -37%** |
| 대기→입장(`wait_to_admit`) p95 | `243.0 ms` | `209.0 ms` | **`191.9 ms`** | **-21.0%** |
| PostgreSQL CPU (60 VU 표본) | `2.13%` *(풀 10 포화)* | `16.88%` | **`8.33%`** | **A1+B1 대비 -50.7%** |
| 미완료 환불(`REFUND_PENDING`) | `377건` | `0건` | **`0건`** | **전량 소진** |
| 오류율 / 중복 결제 / 잔여 슬롯·입장권 | `0% / 0 / 0` | `0% / 0 / 0` | **`0% / 0 / 0`** | **정합성 100% 유지** |

- **반영된 기본값** (`sealed-service/src/main/resources/application.yaml`):
  - `spring.datasource.hikari.maximum-pool-size: 20`
  - `payment.refund.interval-ms: 1000`
  - Redis `owners` 해시 + 단일 Lua `poll` (A2 코드 적용)
- **기타 주요 실측 요약**:
  - **M4 429 정원 초과 스파이크(C1)** (`80 VU × 30s, capacity=50`): 진입 요청의 `57.7~59.7%`를 `429`로 안정 거절하면서 오류율 `0%`, 중복 결제·잔여 슬롯·미소비 입장권·`REFUND_PENDING` 모두 `0건` ([docs/m4-bench/README.md](docs/m4-bench/README.md))
  - **M3-3 동시 등록 경합 수정**: 39,290건 완료 결제 재측정에서 `join`/`poll`/`pay` 오류 `8 → 0건(0%)`, 잔여 Redis 슬롯·미소비 입장권 `1~2 → 0건` ([docs/m3-3-bench/README.md](docs/m3-3-bench/README.md))
  - **M2-P1 Outbox 비동기 릴레이**: 12 VU HTTP TPS `544.58 → 688.01`, 브로커 정지·복구 발행 지연 p95 `77.8s → 26.5s`, `idle in transaction` 최대 `약 6.83s → 0.0s` ([docs/m2-p1/results.md](docs/m2-p1/results.md))

---

## 주요 API

`/api/auth/demo-*`, `/.well-known/jwks.json`, `/actuator/health`, `/actuator/prometheus`를 제외한 모든 API는 `Authorization: Bearer <token>` 헤더가 필요하다.

| 구분 | 메서드 · 경로 | 설명 |
| --- | --- | --- |
| **인증** | `GET /.well-known/jwks.json` | RS256 공개키(JWKS) 조회 (`auth-service`) |
| **데모 로그인** | `GET /api/auth/demo-accounts`, `POST /api/auth/demo-login` | `demo` 프로필 전용 화이트리스트 계정 조회 및 JWT 발급 |
| **선물** | `POST /api/sealeds` | 선물 예약 (`Idempotency-Key` 헤더 필수, `201`) |
| **선물** | `GET /api/sealeds/{id}`, `GET /api/sealeds/sent`, `GET /api/sealeds/received` | 상세 조회(`FOR SHARE` 공개 시각 판정) 및 커서 기반 목록 |
| **선물** | `POST /api/sealeds/{id}/cancel` | 발신자 공개 전 취소 (`204`, 결제 완료 건은 비동기 환불 예약) |
| **결제 대기열** | `POST` / `GET` / `DELETE /api/sealeds/{id}/payment-queue` | 대기열 진입·폴링(`rank`/입장권 반환)·이탈 (`429`/`503` 구분) |
| **결제** | `POST /api/sealeds/{id}/payments`, `GET /api/sealeds/{id}/payments/{key}` | `Admission-Token` + `Idempotency-Key` 결제 승인 및 상태/영수증 복구 조회 |
| **알림** | `GET /api/notifications`, `GET /api/notifications/unread-count`, `PATCH /api/notifications/{id}/read` | 커서 기반 알림 목록, 미확인 건수, 읽음 처리(`204`) |
| **관측성** | `GET /actuator/health`, `GET /actuator/prometheus` | 각 서비스 상태(`show-details: never`) 및 Prometheus 메트릭 노출 |

---

## 로컬 실행 가이드

JDK 17, Node.js 22+, Docker를 준비한다. 루트 `.env.example`을 참고해 `.env`에 PostgreSQL 계정을 설정하고, 각 서비스 프로세스에 `DB_USERNAME`, `DB_PASSWORD`, 그리고 `auth-service`용 RSA 키 경로(`JWT_PRIVATE_KEY` PKCS#8 PEM, `JWT_PUBLIC_KEY` X.509 PEM)를 지정한다. 실제 비밀값·개인 키·`.env`·`application-local.yaml`은 커밋하지 않는다.

### 1. 인프라 실행 (PostgreSQL · Redis · Redpanda)

```bash
docker compose up -d
```

### 2. 백엔드 4개 서비스 실행 (각각 별도 터미널)

데모 프론트엔드에서 원클릭 로그인을 사용하려면 `auth-service`를 `demo` 프로필로 실행한다.

**Windows (PowerShell)**

```powershell
.\gradlew.bat :auth-service:bootRun --args='--spring.profiles.active=demo'
.\gradlew.bat :sealed-service:bootRun
.\gradlew.bat :notification-service:bootRun
.\gradlew.bat :gateway:bootRun
```

**Linux / macOS**

```bash
./gradlew :auth-service:bootRun --args='--spring.profiles.active=demo'
./gradlew :sealed-service:bootRun
./gradlew :notification-service:bootRun
./gradlew :gateway:bootRun
```

### 3. React 데모 프론트엔드 실행

```bash
cd frontend
npm install
npm run dev
```

- 기본 접속 주소: `http://localhost:5173` (Vite dev server가 `/api/*` → `http://localhost:8080`으로 프록시)
- 외부 호스팅(Vercel 등) 전환 시 `VITE_API_BASE_URL` 환경변수로 API 오리진을 지정할 수 있다.
- `sealed-be` / `sealed-fe` 워크트리 기준 분리 실행·CORS/WebSocket Origin 환경변수 계약은 [docs/be-fe-operations.md](docs/be-fe-operations.md)를 참고한다.

### 4. PLG 모니터링 스택 실행 (선택)

기존 `compose.yaml`과 분리된 `compose.monitoring.yml`을 오버레이로 기동한다.

```bash
docker compose -f compose.yaml -f compose.monitoring.yml up -d
```

- **Grafana**: `http://localhost:3000` (기본 계정 `admin` / `admin`, Prometheus·Loki 데이터소스와 HikariCP·HTTP RPS/p95·JVM 대시보드 자동 프로비저닝)
- **Prometheus**: `http://localhost:9090` (호스트 `8080~8083`의 `/actuator/prometheus` 스크랩)
- **Loki**: `http://localhost:3100` (Promtail이 `./logs/*.log`에서 `traceId` 포함 로그 수집)

---

## 검증 명령

통합 테스트는 Testcontainers(PostgreSQL, Redis, Redpanda)가 접근 가능한 Docker 엔진이 필요하다.

| 검증 범위 | Windows (PowerShell) | Linux / macOS |
| --- | --- | --- |
| 전체 백엔드 테스트 | `.\gradlew.bat test` | `./gradlew test` |
| 전체 빌드 (CI 동일) | `.\gradlew.bat build` | `./gradlew build` |
| 모듈 단위 테스트 | `.\gradlew.bat :sealed-service:test` | `./gradlew :sealed-service:test` |
| 프론트엔드 테스트 · 빌드 | `cd frontend; npm test; npm run build` | `cd frontend && npm test && npm run build` |
| 모니터링 Compose 문법 검증 | `docker compose -f compose.yaml -f compose.monitoring.yml config --quiet` | `docker compose -f compose.yaml -f compose.monitoring.yml config --quiet` |

Docker 디스크 공간이 작은 환경에서는 테스트 브로커 전용 `TEST_REDPANDA_TMPFS=rw,size=8g` 환경변수를 사용할 수 있다.

---

## 참고 문서

- [AGENTS.md](AGENTS.md) — 저장소 작업 지침, TDD 및 성능 실측 원칙
- [docs/decisions.md](docs/decisions.md) — M1~M4 아키텍처·성능·관측성 의사결정 및 실험 로그
- [docs/study-roadmap.md](docs/study-roadmap.md) — 백엔드 6대 핵심 축 및 프론트엔드 연결 해설
- [docs/m4-bench/README.md](docs/m4-bench/README.md) — M4 k6 비교(HikariCP · RefundWorker · Redis `owners` 폴링 · 429 스파이크)
- [docs/m3-3-bench/README.md](docs/m3-3-bench/README.md) — M3-3 결제 대기열 k6 실측 및 동시 등록 경합 수정 재측정
- [docs/m2-p1/results.md](docs/m2-p1/results.md) — M2-P1 Outbox 비동기 릴레이 전/후 벤치마크
