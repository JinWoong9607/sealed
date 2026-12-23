# Sealed 작업 지침

## 작업 시작

- 저장소 루트에서 `git status -sb`로 브랜치와 기존 변경을 확인한다. 사용자 변경은 보존하고 작업 관련 파일만 스테이징한다.
- 변경할 모듈의 구현과 테스트를 함께 읽는다. 공통 코드나 서비스 간 계약을 바꿀 때는 호출하는 모듈도 확인한다.

## 임의 설계 금지 & 승인 게이트

- 구현 대안이 여러 가지라면 구현 전에 각 선택지의 장단점과 비용, 성능, 운영 복잡도에 미치는 영향을 비교하고 추천안과 근거를 제시한다. 사용자가 명시적으로 선택하거나 승인할 때까지 해당 구현을 시작하지 않는다. 응답이 없다는 이유로 추천안을 적용하지 않는다.
- 승인된 설계의 범위를 벗어나거나 새 대안으로 바꿔야 한다면 변경 이유와 영향을 설명하고 다시 승인받는다.
- TTL, 커넥션 풀 크기, 캐시 용량 등 성능 설정값은 추측으로 정하지 않는다. 동일한 환경과 부하 시나리오에서 기준값과 후보값을 k6로 비교한다. p95 응답 시간, 처리량, 오류율과 관련 자원 지표를 근거로 값을 제안하고 승인 후 반영한다. 실측할 수 없으면 기존 설정을 유지하고 필요한 실험 조건을 보고한다.

## 실험·의사결정 로그

- 작업을 마칠 때마다, 그리고 k6 부하 테스트를 실행할 때마다 `docs/decisions.md`에 각각 한 줄 이상 추가한다. 실패한 실험도 남긴다.
- 날짜, 작업 또는 가설, 선택과 근거, 변경 전후 수치와 단위, 검증 결과를 기록한다. 부하 테스트는 스크립트 경로, 실행 환경, 부하 수준과 지속 시간, 결과 파일 위치도 남긴다.
- 성능과 무관한 작업은 변경 범위나 검증 항목 수 등 확인 가능한 전후 차이를 적는다. 측정하지 못한 항목은 사유와 함께 미측정으로 표시한다.

## 모듈별 변경

- `auth-service`는 인증과 JWT 발급, JWKS 공개를 담당한다. 토큰 변경 시 정상 검증과 변조 거부를 모두 확인한다.
- `sealed-service`의 이벤트 처리 변경 시 아웃박스 저장과 발행, 중복 소비, 실패 처리에 미치는 영향을 확인한다.
- `gateway`의 라우팅 변경은 대상 서비스의 실제 경로와 대조한다.
- `common-core`의 변경은 전체 모듈을 빌드해 호환성을 확인한다.
- DB 스키마 변경은 해당 서비스의 `src/main/resources/db/migration`에 새 Flyway 버전으로 추가한다. 이미 적용된 마이그레이션은 수정하지 않는다.
- 로컬 설정은 예제 파일을 참고한다. 실제 비밀값, 개인 키, `.env`, `application-local.yaml`은 커밋하거나 로그에 출력하지 않는다.

## 검증

JDK 17과 저장소의 Gradle Wrapper를 사용한다. 통합 테스트는 Testcontainers가 접근할 수 있는 Docker 엔진이 필요하다. 인증 서비스는 PostgreSQL을 사용하고 sealed 서비스는 PostgreSQL, Redis, Redpanda를 사용한다.

저장소 루트에서 변경 범위와 실행 환경에 맞는 명령을 사용한다.

| 범위 | Windows (PowerShell) | Linux (웹 Codex) |
| --- | --- | --- |
| 인증 테스트 | `.\gradlew.bat :auth-service:test` | `./gradlew :auth-service:test` |
| 게이트웨이 테스트 | `.\gradlew.bat :gateway:test` | `./gradlew :gateway:test` |
| 이벤트 및 API 테스트 | `.\gradlew.bat :sealed-service:test` | `./gradlew :sealed-service:test` |
| CI와 같은 전체 검증 | `.\gradlew.bat build` | `./gradlew build` |
| Docker 없이 컴파일 확인 | `.\gradlew.bat classes testClasses` | `./gradlew classes testClasses` |

실패하면 해당 모듈의 `build/test-results/test/`에서 최초 원인을 확인한다. 실행한 명령과 결과, 검증하지 못한 범위를 구분해 보고한다. 컴파일만 성공했거나 테스트가 `NO-SOURCE`인 경우 테스트 통과로 표시하지 않는다.
