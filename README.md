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

## 검증

`./gradlew build`로 전체 검증을 실행한다. Docker 공간이 부족한 환경에서는 테스트 전용 환경 변수
`TEST_REDPANDA_TMPFS`에 Docker tmpfs 마운트 옵션을 지정할 수 있다. 운영 브로커에는 적용되지 않는다.
검증 명령과 설계 근거는 [작업 지침](AGENTS.md)과 [의사결정 로그](docs/decisions.md)에 있다.
