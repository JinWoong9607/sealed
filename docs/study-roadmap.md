# Sealed 코드베이스 학습 로드맵 & 백엔드 핵심 설계 정리

> 이 문서는 **백엔드 포트폴리오 관점**에서 `sealed` 프로젝트를 스스로 완전히 이해하고 설명할 수 있도록 만든 학습 가이드다.
> 프론트엔드(`frontend/`)는 예쁜 UI 자체가 목적이 아니라, **백엔드가 보장하는 보안·동시성·멱등성·장애 복구 계약을 브라우저에서 직접 시연하고 검증하는 클라이언트**로 연결되어 있다.

---

## 1. 이 프로젝트가 중점으로 개발한 6가지 축

단순한 선물 CRUD가 아니라, 실무 분산 백엔드에서 가장 까다로운 **정합성·동시성·장애 격리·실측 기반 튜닝**을 단계별로 해결하는 데 집중했다.

| 번호 | 중점 영역 | 핵심 문제 | 해결 방식 |
| --- | --- | --- | --- |
| **1** | **무상태(Stateless) 인증 경계** | Gateway 뒤 서비스 직접 접근, JWKS 장애와 위조 토큰 혼동, 데모 로그인 오남용 | RS256 JWT + JWKS 이중 검증(Gateway + 각 Servlet 서비스), `401`(위조) vs `503`(JWKS 장애) 분리, `@Profile("demo")` 화이트리스트 로그인 |
| **2** | **시간 기반 공개 & TOCTOU 방어** | 공개 시각 직전 취소와 수신자 조회 경합, 본문 조기 노출, DB 예외 로그에 본문 유출 | DB `clock_timestamp()` 단일 판정, `FOR SHARE` 후 fresh snapshot 재조회, `GlobalExceptionHandler`에서 예외 원문/바인드 로그 차단 |
| **3** | **트랜잭셔널 Outbox & 장애 격리 릴레이** | DB 커밋 후 Kafka 발행 유실, 브로커 장애 시 DB 트랜잭션 장기 점유(`idle in transaction`), 독성 메시지(Head-of-Line Blocking) | 짧은 선점 TX + `claim_token` 임대(`lease_until`) + `SKIP LOCKED` + 제한된 비동기 전송 + 일시/영구 오류 격리(`QUARANTINED`) + 전용 스케줄러 풀 분리 |
| **4** | **이중 멱등 소비 & 알림 파이프라인** | Kafka At-Least-Once 재전송, ACK 후 롤백으로 새 `eventId` 재발행, DLT 전송 실패 시 오프셋 유실 | `processed_event(consumer, event_id)` + `notifications(recipient_id, gift_id, notification_type)` 이중 UNIQUE 제약, DLT 전송 실패 시 예외 전파로 오프셋 보호 |
| **5** | **3단 멱등 결제 & 장애 복구 + 환불 보상** | 중복 결제, PG 타임아웃/응답 유실(`UNKNOWN`), 결제 확정 롤백, 승인 직후 취소·기한 경과 | PostgreSQL 부분 유일 인덱스(`WHERE status <> 'FAILED'`), 요청 지문(SHA-256) 멱등키, TX 밖 PG 호출 + 영수증 재조회 복구, 독립 스레드 환불 워커(`REFUND_PENDING → REFUNDED`) |
| **6** | **Redis Lua 대기열 + DB 입장권 + k6 실측** | 결제 스파이크 백프레셔, Redis 장애 중 기발급자 결제 중단, 동시 승급/폴링 DB 충돌, 추측성 튜닝 | Redis Lua 원자 연산 + DB `payment_admissions` 분리, `ON CONFLICT DO NOTHING` 멱등 등록(k6에서 발견 후 TDD로 수정), k6 실측 기반 의사결정([decisions.md](decisions.md)) |

---

## 2. 전체 아키텍처 & 프론트엔드 ↔ 백엔드 연결 지도

```mermaid
flowchart LR
    FE["frontend (React SPA)<br/>JWT 메모리 보관 · Idempotency-Key · 폴링/복구"]
    GW["gateway (:8080)<br/>GatewaySecurity (JWKS 검증)<br/>라우팅: /api/auth/demo-*, /api/sealeds/**, /api/notifications/**"]
    AUTH["auth-service (:8082)<br/>TokenIssuer · JwksController<br/>DemoAuthController (@Profile demo)"]
    SEALED["sealed-service (:8081)<br/>Gift · PaymentQueue · Payment · Reveal · OutboxRelay · RefundWorker"]
    NOTI["notification-service (:8083)<br/>NotificationConsumer · NotificationController"]
    PG[("PostgreSQL 17<br/>auth_db / sealed_db / notify_db")]
    REDIS[("Redis 8<br/>payment-queue.lua")]
    KAFKA[("Redpanda / Kafka<br/>sealed-events")]

    FE -- "/api/* (Vite proxy or VITE_API_BASE_URL)" --> GW
    GW -- "POST /api/auth/demo-login<br/>GET /api/auth/demo-accounts" --> AUTH
    GW -- "Bearer JWT 검증 후 전달" --> SEALED
    GW -- "Bearer JWT 검증 후 전달" --> NOTI
    GW -. "JWKS 공개키 조회" .-> AUTH
    SEALED -. "JWKS 이중 검증" .-> AUTH
    NOTI -. "JWKS 이중 검증" .-> AUTH
    AUTH --> PG
    SEALED --> PG
    SEALED --> REDIS
    SEALED -- "OutboxRelay 비동기 발행" --> KAFKA
    KAFKA -- "NotificationConsumer 이중 멱등 소비" --> NOTI
    NOTI --> PG
```

---

## 3. 단계별 코드베이스 학습 로드맵

각 단계는 **기반 → 도메인 → 비동기 이벤트 → 결제/대기열 → 프론트 연결 → 성능 실측** 순으로 쌓여 있다. 하루에 1~2단계씩 코드를 직접 열고 테스트를 돌려보며 읽는 것을 권장한다.

### Stage 1. 인증 · Gateway · 보안 경계 (M1 + M4 데모 로그인)

**핵심 학습 목표**
- 왜 중앙 Redis 세션 대신 **RS256 비대칭 키 + JWKS**를 택했는지(장점: 세션 저장소 SPOF 제거, 단점: Access Token 15분 즉시 무효화 불가).
- 왜 Gateway뿐 아니라 `sealed-service`, `notification-service`도 **각자 JWT를 다시 검증(이중 검증)**하는지(내부망 직접 우회 호출 차단).
- **잘못된 토큰(`401`)**과 **JWKS 서버 장애/연결 단절(`503`)**을 왜 구분해야 하는지.
- 데모 로그인 API를 왜 `@Profile("demo")`와 화이트리스트(`sender`/`recipient`)로만 격리했는지.

**읽을 코드**
1. [TokenIssuer.java](../auth-service/src/main/java/com/roqhrcl/auth/token/TokenIssuer.java) / [JwksController.java](../auth-service/src/main/java/com/roqhrcl/auth/token/JwksController.java) / [JwtKeyConfig.java](../auth-service/src/main/java/com/roqhrcl/auth/token/JwtKeyConfig.java)
2. [DemoAuthController.java](../auth-service/src/main/java/com/roqhrcl/auth/demo/DemoAuthController.java) / [DemoAccount.java](../auth-service/src/main/java/com/roqhrcl/auth/demo/DemoAccount.java)
3. [AccessTokens.java](../common-core/src/main/java/com/roqhrcl/common/security/AccessTokens.java) / [ApiSecurity.java](../common-core/src/main/java/com/roqhrcl/common/security/ApiSecurity.java)
4. [GatewaySecurity.java](../gateway/src/main/java/com/roqhrcl/gateway/GatewaySecurity.java) / [gateway/application.yaml](../gateway/src/main/resources/application.yaml)

**프론트엔드 연결 지점**
- [DemoLoginForm.tsx](../frontend/src/features/auth/components/DemoLoginForm.tsx) → `GET /api/auth/demo-accounts`, `POST /api/auth/demo-login` (`{ account }`만 전송, `userId` 임의 지정 불가).
- [auth.tsx](../frontend/src/lib/auth.tsx) & [api-client.ts](../frontend/src/lib/api-client.ts) → 발급받은 JWT를 Web Storage가 아닌 React 메모리에만 저장하고, 백엔드가 `401`을 주면 즉시 세션을 비우고 `/login`으로 이동.

**셀프 체크 질문**
- `auth-service`가 죽은 상태에서 이미 캐시된 `kid`의 토큰과 처음 보는 `kid`의 토큰은 각각 Gateway에서 어떤 HTTP 코드를 받는가? (`GatewaySecurityTest.distinguishesUnavailableJwksFromUnknownKeyAndUsesCache` 확인)

---

### Stage 2. 선물 도메인 · TOCTOU 잠금 · 민감 본문 보호 (M1)

**핵심 학습 목표**
- **DB 시각(`clock_timestamp()` / `statement_timestamp()`) 기준 공개 판정**: 왜 JVM `Instant.now()`나 Redis 지연 큐 대신 DB 시각을 단일 진실 원천(SSOT)으로 삼았는지.
- **PostgreSQL `READ COMMITTED`의 취소-조회 경합(TOCTOU)**: 미커밋 취소 중 수신자가 상세를 조회할 때 왜 `FOR SHARE`로 잠금을 기다린 뒤 **두 번째 `SELECT`(fresh snapshot)**로 공개 여부를 다시 판정하는지.
- **선물 생성 멱등성**: `(sender_id, idempotency_key)` UNIQUE 제약 + 요청 본문 SHA-256 `request_hash`로 동일 재전송(`201`)과 다른 내용 충돌(`409`)을 구분하는 패턴.
- **DB 오류 로그 보호**: `CHECK` 제약 위반 시 PostgreSQL `DETAIL`에 평문 선물 본문이 실려 로그로 새는 문제를 `GlobalExceptionHandler`와 로깅 레벨로 어떻게 차단했는지.

**읽을 코드**
1. [GiftController.java](../sealed-service/src/main/java/com/roqhrcl/sealed/gift/GiftController.java) / [GiftService.java](../sealed-service/src/main/java/com/roqhrcl/sealed/gift/GiftService.java) / [GiftRepository.java](../sealed-service/src/main/java/com/roqhrcl/sealed/gift/GiftRepository.java)
2. [GlobalExceptionHandler.java](../common-core/src/main/java/com/roqhrcl/common/error/GlobalExceptionHandler.java)
3. [V3__create_sealed_gifts.sql](../sealed-service/src/main/resources/db/migration/V3__create_sealed_gifts.sql) / [V13__payment_confirmation.sql](../sealed-service/src/main/resources/db/migration/V13__payment_confirmation.sql)
4. 테스트: [GiftApiTest.java](../sealed-service/src/test/java/com/roqhrcl/sealed/GiftApiTest.java)

**프론트엔드 연결 지점**
- [CreateGiftForm.tsx](../frontend/src/features/gifts/components/CreateGiftForm.tsx) → 제출 시 `Idempotency-Key` UUID를 생성해 실패 재시도 시 **동일 키 재사용**, 입력 수정 시 새 키 회전.
- [GiftDetailCard.tsx](../frontend/src/features/gifts/components/GiftDetailCard.tsx) → 서버가 `@JsonInclude(NON_NULL)`로 `content`를 아예 내려주지 않는 미공개 수신자 응답을 받아 잠금 UI 표시(프론트가 숨기는 게 아니라 서버가 안 내려줌!).

**셀프 체크 질문**
- `GiftRepository.detail()`에서 `FOR SHARE`를 걸면서 바로 `content`를 읽지 않고 쿼리를 두 번 실행하는 이유는 무엇인가?

---

### Stage 3. 공개 스케줄러 · Transactional Outbox · 알림 소비 (M2 + M2-P1)

**핵심 학습 목표**
- **Outbox 패턴의 진화(초기 구현 → P1 개선)**:
  - 초기 문제: 긴 TX 안에서 Kafka ACK를 기다리다 브로커 장애 시 `idle in transaction` 커넥션 고갈 + 공개 스케줄러까지 같은 스레드 풀에 묶여 지연 전파.
  - P1 해결: `DeliveryStore.claim()`(짧은 `REQUIRES_NEW` TX로 `CLAIMED` + `claim_token` + `lease_until` 선점) → `OutboxDispatcher`(제한된 `maxInFlight` 비동기 전송) → `DeliveryStore.finish()`(조건부 `WHERE status='CLAIMED' AND claim_token=?`로 늦은 ACK 무시).
- **선물별 이벤트 순서 보장(`aggregate_sequence`)**: 예약(`1`) → 취소/공개(`2`). 선행 이벤트가 미발행이면 후속을 막되, 영구 오류로 격리(`QUARANTINED`)된 경우 후속 이벤트를 풀어주는 부분 인덱스 설계(V6~V11).
- **공개 워커(`RevealWorker`)**: `FOR UPDATE SKIP LOCKED` + 미결제(`payment_pending`) 제외 + 기록 직전 조건 재검사로 다중 워커·취소 경합 방어.
- **이중 멱등 소비(`NotificationConsumer`)**: `processed_event(consumer, event_id)`(동일 이벤트 재전송 방어) + `notifications(recipient_id, gift_id, notification_type)`(ACK 후 롤백으로 새 `eventId`가 재발행돼도 알림 1건만 생성).
- **전용 스레드 풀 격리**: `relayScheduler`, `revealScheduler`, `queueSchedulerPool`, `refundScheduler`를 분리해 한 작업의 장애가 다른 작업에 전파되지 않게 설계.

**읽을 코드**
1. [RevealWorker.java](../sealed-service/src/main/java/com/roqhrcl/sealed/reveal/RevealWorker.java) / [RevealScheduler.java](../sealed-service/src/main/java/com/roqhrcl/sealed/reveal/RevealScheduler.java)
2. [OutboxWriter.java](../common-core/src/main/java/com/roqhrcl/common/outbox/OutboxWriter.java) / [DeliveryStore.java](../common-core/src/main/java/com/roqhrcl/common/outbox/DeliveryStore.java) / [OutboxDispatcher.java](../common-core/src/main/java/com/roqhrcl/common/outbox/OutboxDispatcher.java) / [OutboxRelay.java](../common-core/src/main/java/com/roqhrcl/common/outbox/OutboxRelay.java) / [RetryPolicy.java](../common-core/src/main/java/com/roqhrcl/common/outbox/RetryPolicy.java)
3. [NotificationConsumer.java](../notification-service/src/main/java/com/roqhrcl/notification/NotificationConsumer.java) / [NotificationController.java](../notification-service/src/main/java/com/roqhrcl/notification/NotificationController.java)
4. 마이그레이션: [V4](../sealed-service/src/main/resources/db/migration/V4__pending_reveal.sql), [V6~V11](../sealed-service/src/main/resources/db/migration/)
5. 테스트: [RelayRecoveryTest.java](../sealed-service/src/test/java/com/roqhrcl/sealed/RelayRecoveryTest.java), [RevealSchedulerTest.java](../sealed-service/src/test/java/com/roqhrcl/sealed/RevealSchedulerTest.java), [NotificationConsumerTest.java](../notification-service/src/test/java/com/roqhrcl/notification/NotificationConsumerTest.java)

**프론트엔드 연결 지점**
- [NotificationList.tsx](../frontend/src/features/notifications/components/NotificationList.tsx) & [UnreadNotificationBadge.tsx](../frontend/src/features/notifications/components/UnreadNotificationBadge.tsx) → `GET /api/notifications`, `GET /api/notifications/unread-count`, `PATCH /api/notifications/{id}/read`(멱등 읽음 처리).

**셀프 체크 질문**
- Kafka 브로커가 ACK를 보냈는데 `DeliveryStore.finish()` 직전에 프로세스가 죽으면 어떤 일이 벌어지며, 최종적으로 알림은 몇 개 생성되는가?

---

### Stage 4. 3단 멱등 결제 · 미확정(`UNKNOWN`) 복구 · 독립 환불 워커 (M3-1, M3-2, M3-3)

**핵심 학습 목표**
- **상태 머신 & DB 제약**: `PROCESSING → UNKNOWN / PAID / FAILED / REFUND_PENDING → REFUNDED`. PostgreSQL 부분 유일 인덱스(`WHERE status <> 'FAILED'`)로 선물당 비실패 결제를 DB 레벨에서 최대 1건으로 강제(Redis 락은 DB 제약을 대체할 수 없음).
- **트랜잭션 분리(`PaymentService`는 `@Transactional(NEVER)`)**:
  1. **TX 1 (`PaymentStore.reserve`)**: 선물 `FOR UPDATE` → 기존 멱등키 재전송 확인(지문 대조) → `payments(PROCESSING)` 삽입 → `payment_admissions.consumed = true` 소비 → 커밋.
  2. **TX 밖 (`pg.charge`)**: DB 커넥션을 쥔 채 외부 PG I/O를 기다리지 않음! 시도 UUID를 PG 멱등키로 전달.
  3. **TX 2 (`PaymentStore.finish`)**: 선물 `FOR UPDATE` 재획득 → 승인됐더라도 그사이 취소되었거나 공개 기한이 지났다면 즉시 `REFUND_PENDING`으로 전환; 정상 승인이면 `payment_pending = false` + `PAID` + `SealedGiftScheduled` Outbox 기록을 한 TX에 커밋.
- **미확정(`UNKNOWN`) 복구**: 타임아웃/응답 유실 시 실패로 단정해 새 결제를 열지 않고, `GET /payments/{key}`와 `PaymentReconciler`가 PG 영수증(`mock_pg_receipts`)을 재조회해 결과를 수렴.
- **독립 환불 보상(`RefundWorker` / `RefundReconciler`)**: 결제 취소 또는 지연 승인으로 생긴 `REFUND_PENDING`을 전용 스레드(`refundScheduler`)가 재시도하고, `mock_pg_refunds(payment_id PK)`로 중복 환불 효과를 차단.

**읽을 코드**
1. [PaymentStatus.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentStatus.java) / [V12](../sealed-service/src/main/resources/db/migration/V12__create_payment_ledger.sql) / [V13](../sealed-service/src/main/resources/db/migration/V13__payment_confirmation.sql) / [V14](../sealed-service/src/main/resources/db/migration/V14__payment_admissions_and_refunds.sql)
2. [PaymentController.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentController.java) / [PaymentService.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentService.java) / [PaymentStore.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentStore.java) / [PaymentRequests.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentRequests.java)
3. [MockPgAdapter.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/MockPgAdapter.java) / [PaymentReconciler.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentReconciler.java) / [RefundWorker.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/RefundWorker.java) / [RefundReconciler.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/RefundReconciler.java)

**프론트엔드 연결 지점**
- [PaymentCheckoutPanel.tsx](../frontend/src/features/payments/components/PaymentCheckoutPanel.tsx):
  - `POST /api/sealeds/{id}/payments`에 `Admission-Token` + `Idempotency-Key` UUID 헤더 전송.
  - 응답 유실(네트워크/5xx)이나 `PROCESSING`/`UNKNOWN`이면 **절대 새 키를 발급하지 않고** 기존 키로 `GET /api/sealeds/{id}/payments/{key}`를 제한 재조회.
  - `FAILED`일 때만 사용자가 명시적으로 "새 키로 재결제"를 눌러 새 UUID + 대기열 재입장.
  - `POST /api/sealeds/{id}/cancel` 이후 기존 결제 키로 `REFUND_PENDING → REFUNDED` 전이를 확인.

**셀프 체크 질문**
- `PaymentService.pay()`에 `@Transactional(propagation = Propagation.NEVER)`를 명시한 이유와, TX 2(`finish`)에서 `sealed_gifts`에 `FOR UPDATE`를 다시 거는 이유는 무엇인가?

---

### Stage 5. Redis Lua 대기열 + DB 입장권 + 동시 등록 경합 해결 (M3-3 + k6 수정)

**핵심 학습 목표**
- **왜 Redis + DB 하이브리드(A3 / B1)인가**:
  - 대기열 FIFO 순번·정원(`capacity`)·동시 슬롯(`slots`)·만료 인덱스는 Redis Lua([payment-queue.lua](../sealed-service/src/main/resources/payment-queue.lua))에서 단일 원자 연산으로 처리.
  - 승급된 입장권은 PostgreSQL `payment_admissions`에 등록해, **발급 이후 Redis가 죽어도 첫 결제·조회·복구는 정상 진행**되게 분리.
  - 세대 펜스(Generation Fence): 지연된 `release`가 새로 발급된 입장권 슬롯을 지우지 못하도록 `HGET tokens member == token` 일치 시에만 제거.
- **k6 부하 테스트로 잡아낸 실제 동시성 버그 (가장 좋은 면접 스토리!)**:
  - 현상: `slots=8/16` 부하에서 `join`/`poll` 0.006~0.015% 희귀 오류(총 8건) + 잔여 Redis 슬롯 1건·미소비 입장권 1~2건 누수.
  - 원인: 승급 스레드와 폴링 스레드가 동일 `(gift_id, token)`을 동시 `register()`할 때, `ON CONFLICT(gift_id) DO UPDATE`가 `token UNIQUE` 제약(`payment_admissions_token_key`) 충돌을 잡지 못해 `23505` 발생 → `catch` 블록이 Redis 슬롯을 해제하고 `503` 반환.
  - 해결: `INSERT ... ON CONFLICT DO NOTHING`(모든 유니크 제약 흡수) → 미등록 시 만료/소비 행 조건부 `UPDATE` → `registered(consumed OR expires_at > clock_timestamp())`로 진행 중 결제 슬롯 조기 해제까지 차단 → 재측정 결과 39,290건 완료 결제에서 **오류 0%, 누수 0건**.

**읽을 코드**
1. [payment-queue.lua](../sealed-service/src/main/resources/payment-queue.lua)
2. [PaymentQueue.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentQueue.java) (`enter`, `promote`, `persistAdmission`, `register`, `complete`)
3. [QueueScheduler.java](../sealed-service/src/main/java/com/roqhrcl/sealed/payment/QueueScheduler.java)
4. 테스트: [PaymentApiTest.java](../sealed-service/src/test/java/com/roqhrcl/sealed/PaymentApiTest.java) (특히 `concurrentRegisterForSameAdmissionSucceedsWithoutLeakingSlot`, `concurrentReregisterAndLateRegisterPreserveActiveSlot`, `redisUnavailableOnlyBlocksEntry`, `leaveWhileRegisteringRevokesLateInsert`)
5. 실측 보고서: [docs/m3-3-bench/README.md](m3-3-bench/README.md)

**프론트엔드 연결 지점**
- [PaymentCheckoutPanel.tsx](../frontend/src/features/payments/components/PaymentCheckoutPanel.tsx) → `POST/GET/DELETE /payment-queue`, 서버 `rank` 그대로 표시(가짜 순번 금지) + 클라이언트 경과 시간, `429`(제한 재시도) vs `503`(이용 불가) 구분, `token` 메모리 전용 보관.

**셀프 체크 질문**
- PostgreSQL에서 `ON CONFLICT(gift_id) DO UPDATE`와 타겟 없는 `ON CONFLICT DO NOTHING`은 테이블에 유니크 인덱스가 2개(`PK(gift_id)`, `UNIQUE(token)`) 있을 때 어떻게 다르게 동작하는가?

---

### Stage 6. 성능 실측 & 앞으로 남은 M4 과제 (실측으로 배우는 단계)

이 프로젝트는 **"추측으로 설정값을 바꾸지 않고, k6 실측 + DB/자원 지표로 근거를 남긴다"**는 원칙을 따랐다.

**이미 기록된 실측 증거 읽어보기**
- M2 Outbox/Relay 병목 감사 및 P1 개선 비교: [docs/m2-p1/results.md](m2-p1/results.md)
- M3-3 결제 대기열 `slots=1 vs 8 vs 16` 비교 및 동시 등록 경합 수정 전/후: [docs/m3-3-bench/README.md](m3-3-bench/README.md)
- 전체 TDD·설계·실험 히스토리: [docs/decisions.md](decisions.md)

**M3-3 k6에서 이미 발견해 둔 M4 개선 후보 (다음에 직접 파고들 주제)**
1. **폴링 DB 조회와 HikariCP 기본 풀(10) 경합**: `GET /payment-queue`가 매번 `checkOwner` DB 조회를 수행해 60 VU에서 커넥션 풀을 포화시킴(`slots=8`: 232.6→160.0 TPS). 풀 크기 비교(`10` vs `20`) 및 폴링 경로 경량화 실험 대상.
2. **`RefundWorker` 처리 상한 초과**: 기본 설정(`interval-ms=5000, batch-size=100` = 최대 20건/초)이 `slots=16` 취소율(약 25건/초)을 못 따라가 `REFUND_PENDING`이 누적됨. 주기/배치 크기 비교 실험 대상.
3. **정원 초과(`429`) 스파이크 시나리오**: `VU > capacity` 구간에서 백프레셔 응답 지연과 정합성 검증.

---

## 4. 백엔드 ↔ 프론트엔드 계약 요약표

프론트엔드 코드를 볼 때 "이 화면이 백엔드의 어떤 불변식을 증명하는지" 바로 매핑할 수 있는 표다.

| 화면 / 파일 | 호출 API & 핵심 헤더 | 연결된 백엔드 불변식 |
| --- | --- | --- |
| 데모 로그인 ([DemoLoginForm.tsx](../frontend/src/features/auth/components/DemoLoginForm.tsx)) | `GET /api/auth/demo-accounts`<br/>`POST /api/auth/demo-login` | `@Profile("demo")` 격리, 화이트리스트 계정만 발급, JWKS 검증 호환 |
| API 클라이언트 ([api-client.ts](../frontend/src/lib/api-client.ts), [auth.tsx](../frontend/src/lib/auth.tsx)) | `Authorization: Bearer <jwt>` | JWT 메모리 전용 보관(Web Storage 미사용), `401` 시 즉시 세션 정리 |
| 선물 생성 ([CreateGiftForm.tsx](../frontend/src/features/gifts/components/CreateGiftForm.tsx)) | `POST /api/sealeds`<br/>`Idempotency-Key: <uuid>` | `(sender_id, idempotency_key)` + SHA-256 지문으로 중복 예약 차단 |
| 선물함 · 상세 ([GiftList.tsx](../frontend/src/features/gifts/components/GiftList.tsx), [GiftDetailCard.tsx](../frontend/src/features/gifts/components/GiftDetailCard.tsx)) | `GET /api/sealeds/sent\|received`<br/>`GET /api/sealeds/{id}` | 미결제 선물 수신자 비공개, `FOR SHARE` 후 fresh snapshot으로 공개 전 본문 차단 |
| 결제 대기열 ([PaymentCheckoutPanel.tsx](../frontend/src/features/payments/components/PaymentCheckoutPanel.tsx)) | `POST/GET/DELETE /api/sealeds/{id}/payment-queue` | Redis Lua FIFO `rank`·정원(`429`)·장애(`503`)·이탈 즉시 슬롯 반환 |
| 입장권 결제·복구 ([PaymentCheckoutPanel.tsx](../frontend/src/features/payments/components/PaymentCheckoutPanel.tsx)) | `POST /api/sealeds/{id}/payments` (`Admission-Token`, `Idempotency-Key`)<br/>`GET /api/sealeds/{id}/payments/{key}` | 3단 멱등 결제, `UNKNOWN`/응답 유실 시 동일 키 재조회, `FAILED`만 새 키 재시도, `403`/`409` 분리 |
| 취소 · 환불 ([gift-detail.tsx](../frontend/src/app/routes/app/gift-detail.tsx)) | `POST /api/sealeds/{id}/cancel`<br/>`GET /api/sealeds/{id}/payments/{key}` | 공개 전 취소 잠금, `PAID → REFUND_PENDING → REFUNDED` 독립 워커 보상 |
| 알림 ([NotificationList.tsx](../frontend/src/features/notifications/components/NotificationList.tsx)) | `GET /api/notifications`<br/>`GET /api/notifications/unread-count`<br/>`PATCH /api/notifications/{id}/read` | `RevealWorker → OutboxRelay → Kafka → NotificationConsumer` 이중 멱등 소비, 멱등 읽음 |

---

## 5. 추천 학습 루틴 (코드 읽기 + 테스트 실행)

코드를 눈으로만 보지 말고, 각 Stage의 **핵심 통합 테스트 1개씩**을 열어 "이 테스트가 어떤 장애·경합을 일부러 재현하는지"를 따라가면 가장 빠르게 체화된다.

1. **Day 1 (Stage 1~2)**: `GatewaySecurityTest` + `GiftApiTest` 읽기 → JWT 이중 검증과 `FOR SHARE` TOCTOU 방어 원리 정리
2. **Day 2 (Stage 3)**: `OutboxRelay` / `DeliveryStore` / `NotificationConsumer` + `RelayRecoveryTest` 읽기 → `idle in transaction` 제거와 이중 멱등 소비 흐름을 그림으로 직접 그려보기
3. **Day 3 (Stage 4~5)**: `PaymentService` / `PaymentStore` / `PaymentQueue` / `payment-queue.lua` + `PaymentApiTest` 읽기 → TX 분리, `UNKNOWN` 복구, `ON CONFLICT DO NOTHING` 수정 이유를 면접 답변(2분 요약)으로 말해보기
4. **Day 4 (Stage 6)**: `docs/m3-3-bench/README.md` + `docs/m2-p1/results.md` 읽기 → M4에서 직접 실험할 HikariCP/폴링/RefundWorker 가설 세우기
