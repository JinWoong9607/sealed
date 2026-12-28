# M3-3 결제 대기열과 환불 보상 작업 인계

2026-12-27 KST · **신규 테스트 6건 Green까지 진행** · 리팩토링 및 모듈 회귀 검증 대기

| 항목 | 현재 상태 |
|---|---|
| 기준 | `origin/feat/m3-2-payment-api` · `1f43c4d376c46fc252ace83a36ad657590fd564b` |
| 작업 브랜치 | `feat/m3-3-payment-queue` |
| 저장 위치 | 현재 PC의 작업 트리. 변경 파일과 신규 미추적 파일이 함께 있으며 기준 SHA만 체크아웃하면 구현이 포함되지 않는다. |
| Git | M3-3 커밋·Push·PR 생성·main 병합 미실행 |
| 승인 | [선택지 비교](m3-3-options.md)의 A3 / B1 / C3. 문서 작성 당시 추천보다 이후 사용자 승인이 우선한다. |

## 1. 구현한 흐름

### A3 · Redis 승급과 DB 입장권

1. [PaymentController](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentController.java)가 JWT 발신자와 선물 ID를 전달한다. [PaymentQueue](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentQueue.java)가 소유권과 신규 진입 가능 여부를 확인한다.
2. [Lua 스크립트](../sealed-service/src/main/resources/payment-queue.lua)가 선물 ID를 기준으로 중복 진입을 막고 대기 순번을 관리한다. 정원에는 대기와 입장을 모두 포함한다. 정원 초과는 429, Redis 접근 실패는 503으로 처리한다.
3. 승급 뒤 PostgreSQL에 입장권을 등록한다. DB 쓰기가 실패하면 같은 토큰이 소유한 Redis 슬롯만 반환한다. Redis와 DB 사이에는 단일 트랜잭션이 없으므로 장애 경합 검증이 남아 있다.
4. [PaymentStore.reserve](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentStore.java)는 기존 요청 재전송 여부를 먼저 확인한다. 신규 결제는 선물 잠금과 DB 시각 검사를 거쳐 원장 생성·입장권 소비·멱등키 기록을 한 트랜잭션에 묶는다. 유효하지 않은 입장권은 403으로 거절한다.

### B1 · 슬롯 반환과 만료 회수

[PaymentService](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentService.java)는 신규 결제 처리 종료 시 슬롯 반환과 후속 승급을 시도한다. 명시적 이탈 시 미사용 DB 입장권과 Redis 항목을 제거한다. 요청 경로와 [QueueScheduler](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/QueueScheduler.java)가 만료 인덱스를 정리하고 대기자를 승급시킨다. Redis 장애 중 실제 결제 응답 지연과 복구 동작은 아직 측정하지 않았다.

### C3 · 환불 전용 워커

승인 확인 시 공개 기한이 지났거나 선물이 취소되면 기존 원장 흐름이 `REFUND_PENDING`을 기록한다. [RefundReconciler](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/RefundReconciler.java)는 [PaymentReconciler](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentReconciler.java)와 다른 스레드에서 [RefundWorker](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/RefundWorker.java)를 실행한다. [MockPgAdapter](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/MockPgAdapter.java)는 승인 영수증과 금액을 확인하고 결제 UUID당 환불 한 건을 기록한다. PG 성공 후 조건부 갱신으로 `REFUNDED`를 확정한다. 외부 실결제망은 연결하지 않았다.

[Flyway V14](../sealed-service/src/main/resources/db/migration/V14__payment_admissions_and_refunds.sql)에 입장권 테이블 `payment_admissions`, 모의 환불 영수증 테이블 `mock_pg_refunds`, 환불 대상 인덱스 `refund_recovery`를 추가했다. V13 이전 파일은 유지했다.

## 2. API 및 설정

아래 경로의 공통 접두사는 `/api/sealeds/{giftId}`다. [Gateway 설정](../gateway/src/main/resources/application.yaml)의 `/api/sealeds/**`와 경로를 대조했다. Gateway를 통한 실제 요청은 미검증이다.

| 메서드와 경로 | 동작 |
|---|---|
| POST `/payment-queue` | 진입 또는 중복 조회. WAITING이면 1부터 시작하는 rank, ADMITTED면 token을 반환한다. |
| GET `/payment-queue` | 순번 또는 입장권 조회 |
| DELETE `/payment-queue` | 명시적 이탈, 성공 시 204 |
| POST `/payments` | 신규 요청에 Admission-Token과 Idempotency-Key 헤더 및 amount 본문 사용 |
| GET `/payments/{key}` | 기존 결제 조회 및 미확정 결과 복구 |

현재 코드의 기능 확인용 기본값을 기록했다. **M4 k6 검증 전이며 운영 권장값으로 승인되지 않았다.**

| 설정 | 현재 기본값 |
|---|---:|
| payment.queue.capacity / slots | 100건 / 1건 |
| payment.queue.wait-ms / admit-ms | 60,000ms / 30,000ms |
| payment.queue.interval-ms | 1,000ms |
| payment.refund.interval-ms | 5,000ms |
| payment.refund.batch-size | payment.reconcile.batch-size 상속, 미설정 시 100건 |

## 3. TDD 실행 증거

Windows JDK 17, Gradle Wrapper, WSL Docker 및 Testcontainers를 사용했다. 최초 Docker 연결 오류 6건은 Red에서 제외했다. Green 과정에서 Redis 스크립트 생성자 컴파일 오류와 스케줄러 빈 이름 충돌을 수정했다.

| 테스트 | Red에서 확인한 원인 | Green에서 확인한 동작 |
|---|---|---|
| rejectsForgedAdmission | 위조 토큰으로 200 | 403, 원장 추가 0건 |
| fifoCapAndLeave | 진입 404 | 중복 순번 유지, 초과 429, 이탈 후 토큰 거절과 다음 입장 |
| registrationFailureReturnsSlot | 입장권 테이블 부재 | DB 제약으로 등록을 거절하면 503, 단일 슬롯에 다른 선물 즉시 입장 |
| waitingPastDeadlineCannotCharge | 진입 404 | 대기 중 기한 경과 후 진입·결제 409, 원장 추가 0건 |
| refundRetriesAfterLostResponse | 진입 404 | 지연 승인 후 환불 성공, 로컬 갱신 실패 시 재처리해 REFUNDED 및 환불 기록 1건 |
| refundsHaveDedicatedThread | 전용 풀 부재 | 두 스케줄러의 바인딩과 실제 실행 스레드 분리 |

**Red 6건 실패 → Green 6건 통과**. [PaymentApiTest](../sealed-service/src/test/java/com/roqhrcl/sealed/PaymentApiTest.java) 5건과 [InfrastructureTest](../sealed-service/src/test/java/com/roqhrcl/sealed/InfrastructureTest.java) 1건이다. 마지막 JUnit XML 기준 실패·오류·생략은 모두 0건이다. 문서 작성 시 기존 XML을 재확인했다.

### 재현 명령

저장소 루트에서 Docker 엔진과 JDK 17을 확인한다. 아래 Docker 주소는 당시 이 PC에 구성돼 있던 로컬 연결이다.

```powershell
$env:DOCKER_HOST = 'tcp://127.0.0.1:2375'
.\gradlew.bat :sealed-service:test `
  --tests '*PaymentApiTest.rejectsForgedAdmission' `
  --tests '*PaymentApiTest.fifoCapAndLeave' `
  --tests '*PaymentApiTest.registrationFailureReturnsSlot' `
  --tests '*PaymentApiTest.waitingPastDeadlineCannotCharge' `
  --tests '*PaymentApiTest.refundRetriesAfterLostResponse' `
  --tests '*InfrastructureTest.refundsHaveDedicatedThread' --rerun
```

로컬 실행 로그는 `build/m33red2.log`, `build/m33green3.log`에 있다. JUnit XML은 `sealed-service/build/test-results/test/`에 있으며 다음 실행 또는 clean으로 교체될 수 있다.

## 4. 다음 세션 작업 순서

1. `git status -sb`로 현재 브랜치와 미추적 파일을 확인한다. 기존 M2 측정 보고서 `docs/m2-local-2026-12-27.md`는 M3-3 커밋에서 제외한다.
2. 기존 PaymentApiTest의 pay 도우미가 토큰을 보내지 않는 문제를 정비한다. 신규 결제와 동일 키 재전송을 구분하고 M3-2 권한·멱등·동시성 기대값을 보존한다.
3. Redis 중단 중 신규 진입 503, 기발급권 첫 결제, 기존 조회·복구를 검증한다. 만료·승급·이탈 경합, DB 등록 실패 중 Redis 단절, 이전 토큰의 지연 반환도 확인한다.
4. DB와 Redis의 입장권 만료 시각 차이 및 승급 직후 이탈 경합을 재현한다. PG 자체 환불 실패, 동시 워커, 실패 행 뒤 정상 행 진행을 별도 검증한다.
5. 리팩토링 후 같은 6건을 재검증하고 `.\gradlew.bat :sealed-service:test :gateway:test`를 실행한다. 전체 build와 M4 부하 측정은 이번 검증에 포함하지 않는다.
6. [의사결정 로그](decisions.md)에 실제 결과를 추가하고 관련 파일만 커밋해 작업 브랜치로 Push한다. PR 생성과 main 병합은 보류한다.
