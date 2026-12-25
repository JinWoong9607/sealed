# Sealed

텍스트 선물을 예약하고 지정한 시각에 수신자에게 공개한다. 자기 자신에게도 보낼 수 있다.

## 로컬 실행

JDK 17과 Docker를 준비한다. 루트의 `.env.example`을 참고해 `.env`에 PostgreSQL 계정 정보를 설정하고
`docker compose up -d`로 PostgreSQL, Redis, Redpanda를 실행한다. 서비스 프로세스에는
`DB_USERNAME`, `DB_PASSWORD`를 같은 계정으로 설정한다. 인증 서비스에는 별도 보관한 RSA 키의
리소스 URI를 `JWT_PRIVATE_KEY`(PKCS#8 PEM), `JWT_PUBLIC_KEY`(X.509 PEM)에 지정한다.
각 모듈의 로컬 예제 파일도 참고한다. 실제 키와 환경 파일을 Git에 포함하지 않는다.

각각 별도 터미널에서 실행한다.

```sh
./gradlew :auth-service:bootRun
./gradlew :sealed-service:bootRun
./gradlew :gateway:bootRun
```

Gateway(8080)는 원본 Bearer 토큰을 sealed-service(8081)로 전달한다.
양쪽 모두 auth-service(8082)의 `/.well-known/jwks.json`으로 RS256 서명을 확인하고
`iss=sealed-auth`, 만료 전인 `exp`, 양의 long 문자열 `sub`를 요구한다.
주소는 `JWKS_URI`, `SEALED_URI`로 변경할 수 있다. 인증 서비스에 공개 로그인 API는 아직 없다.
테스트는 임시 키와 테스트용 토큰을 사용한다.

두 서비스의 인증 실패 응답은 `application/problem+json`이다.

| 조건 | HTTP | code |
| --- | --- | --- |
| 토큰 누락, 서명·만료·발급자·사용자 검증 실패, 정상 JWKS에 없는 키 | 401 | UNAUTHORIZED |
| JWKS를 새로 조회해야 하는데 네트워크 또는 서버 장애로 검증 불가 | 503 | JWKS_UNAVAILABLE |

각 프로세스에서 이미 캐시한 유효한 키로 검증할 수 있으면 장애 중에도 요청을 처리한다.
캐시가 비었거나 만료된 경우에는 검증을 생략하지 않는다. 키 교체 시 같은 kid를 재사용하지 않는다.
캐시 수명과 공개키 회전 정책은 이번 변경 범위에 포함하지 않았다.

## API

모든 요청에 `Authorization: Bearer <token>`이 필요하다. 발신자는 검증된 sub에서 가져온다.

| 메서드와 경로 | 응답 |
| --- | --- |
| POST /api/sealeds | 201 예약 결과. Idempotency-Key 헤더 필수 |
| GET /api/sealeds/{id} | 200 발신자 또는 수신자의 상세 조회 |
| GET /api/sealeds/sent | 200 보낸 선물 목록 |
| GET /api/sealeds/received | 200 받은 선물 목록 |
| POST /api/sealeds/{id}/cancel | 204 발신자만 공개 전에 취소 가능. 재취소도 204 |

예약 요청 예시

```json
{"recipientId":42,"title":"생일 축하해","content":"오늘을 기다렸어.","revealAt":"2099-03-01T00:00:00Z"}
```

- 수신자 ID는 양수만 검사한다. 사용자 실존 확인, 결제, 실물 상품, 알림은 M1에서 제외했다.
- 멱등키는 공백 없는 ASCII 출력 문자 1~255자다. 같은 발신자·키·요청은 기존 선물을 반환한다.
  요청이 다르거나 공개 후 취소하면 409다. 잘못된 입력은 400, 인증 실패는 401, 권한이 없거나 없어진 선물은 404다.
- 목록은 생성 시각과 ID 내림차순이다. limit은 1~100(기본 20)이며 다음 페이지에는 마지막 행의
  createdAt과 id를 각각 before, beforeId로 함께 전달한다. 목록에는 본문이 없다.
- 상세 조회에서 발신자는 항상 본문을 볼 수 있다. 수신자는 공개 시각부터 볼 수 있고 취소된 선물은
  메타데이터만 볼 수 있다. 자기 선물에는 발신자 권한이 우선한다. 상태는 SCHEDULED, REVEALED, CANCELED다.
- 본문은 DB에 평문으로 저장한다. DB 접근 권한을 제한하고 요청·응답 본문과 SQL 바인드 값을 로그에 남기지 않는다.
- 예약과 취소는 각각 Outbox에 이벤트를 기록한다. 공개는 DB 조회 시각으로 판단하며 공개 이벤트는 M2에서 다룬다.

## 동시성 및 본문 보호

- 상세 조회는 PostgreSQL READ COMMITTED에서 권한이 있는 행을 먼저 `FOR SHARE`로 잠근다.
  취소가 진행 중이면 그 트랜잭션 종료까지 대기한다. 잠금 후 별도 SELECT에서 현재 상태와 공개 시각을
  재판정한다. 취소 커밋 시 수신자 본문은 비공개다. 롤백 후 공개 시각이 지났다면 열람할 수 있다.
  공유 잠금을 위해 상세 조회는 쓰기 가능한 트랜잭션을 사용하며 잠금 경합 시 응답이 지연될 수 있다.
- 목록은 잠금 없이 조회하므로 미커밋 취소의 이전 상태가 잠시 보일 수 있다. 목록 쿼리와
  `GiftSummaryResponse`에는 본문 필드가 없다. 상세 및 예약 응답은 `GiftDetailResponse`를 사용한다.
- 같은 발신자·키로 동시에 예약하면 동일 요청은 같은 ID로 201 두 건을 받는다. 서로 다른 요청에서는
  한 건만 201이고 다른 요청은 409 `IDEMPOTENCY_KEY_CONFLICT`다. 선물과 예약 Outbox는 각 한 건이다.
- MVC에서 처리한 DB 오류는 500 `DATABASE_ERROR`와 오류별 추적 ID를 반환한다. 애플리케이션 로그에는
  추적 ID, 오류 코드, 예외 클래스, SQLState와 형식을 검증한 제약 이름만 기록한다. 원본 예외, 실패 행과
  바인드 값은 제외한다. PostgreSQL 서버, 프록시 및 외부 관측 도구의 로그는 별도 관리가 필요하다.

## 검증

`./gradlew build`로 전체 검증을 실행한다. Docker 공간이 부족한 환경에서는 테스트 전용 환경 변수
`TEST_REDPANDA_TMPFS`에 Docker tmpfs 마운트 옵션을 지정할 수 있다. 운영 브로커에는 적용되지 않는다.
검증 명령과 설계 근거는 [작업 지침](AGENTS.md)과 [의사결정 로그](docs/decisions.md)에 있다.

### M1 보완 검증 기록 (2026-12-25)

JDK 17과 Docker에서 아래 명령이 성공했다. 작은 Docker VFS 환경이라 sealed-service의 테스트를
클래스별 JVM으로 분리하고 테스트 브로커에만 `TEST_REDPANDA_TMPFS=rw,size=8g`를 사용했다.

```sh
./gradlew :auth-service:test :gateway:test :sealed-service:test
./gradlew build
```

JUnit XML 기준 인증 4건, Gateway 3건, 선물 서비스 30건으로 총 37건 통과(실패·오류·생략 0건).
Gateway는 직전 모듈 테스트에서 실행되어 묶음 명령에서 UP-TO-DATE였다. 전체 build는 같은 결과를
재사용했다. common-core 자체 테스트는 NO-SOURCE다. 검증 범위에는 취소 커밋·롤백 대기, 실제 DB
제약 위반 로그, JWKS 장애와 캐시, 같은 키의 동시 POST가 포함된다. 부하 성능은 측정하지 않았다.
