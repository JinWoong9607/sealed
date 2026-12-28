# M3-3 결제 대기열·환불 k6 부하 테스트 설계 및 결과

2026-12-27 KST · 기준 커밋 `8e4442cf670cfceb24c6dda266095c0e02d88c8c` · 프로덕션 기본 설정 미변경

## 1. 목적

M3-3의 아키텍처 정책(A3 / B1 / C3)은 기능·경합 통합 테스트 87건으로 검증했지만, 코드에 들어 있는 수치(`payment.queue.slots=1`, `capacity=100`, `wait-ms=60000`, `admit-ms=30000`, `interval-ms=1000`, `payment.refund.interval-ms=5000`, `batch-size=100`)는 기능 확인용 기본값이다.

`AGENTS.md` 원칙에 따라 설정값을 추측으로 바꾸지 않고, 동일한 환경과 시나리오에서 기준값(`slots=1`)과 후보값(`slots=8`, `slots=16`)을 실측 비교해 처리량·지연·오류율·정합성·자원 지표를 근거로 병목과 개선 대상을 파악하기 위해 이번 테스트를 설계했다.

## 2. 왜 이렇게 설정했는가

### 2.1 시나리오 선택 — 결제·대기열 전용 E2E ([load.js](load.js))

기존 M2 스크립트([docs/m2-audit/load.js](../m2-audit/load.js))는 선물 생성·조회·취소·알림만 호출하고 `/payment-queue`와 `/payments`를 거치지 않는다. M2 알림 파이프라인을 동시에 섞으면 병목 원인이 대기열/결제인지 Outbox/알림인지 분리하기 어려우므로 M3-3 전용 흐름만 측정했다.

각 VU는 아래 흐름을 반복한다.

1. `POST /api/sealeds` (`create`): 매 반복 고유 `Idempotency-Key`로 미결제 선물 생성 (`201`)
2. `POST /api/sealeds/{giftId}/payment-queue` (`queue_join`): 대기열 진입 (`ADMITTED` / `WAITING` / `429`)
3. `GET /api/sealeds/{giftId}/payment-queue` (`queue_poll`): `WAITING`일 때만 `ADMITTED`가 될 때까지 폴링
4. `POST /api/sealeds/{giftId}/payments` (`pay`): 발급받은 `Admission-Token`으로 결제 확정 (`200 PAID`)
5. `POST /api/sealeds/{giftId}/cancel` (`cancel`): 결제 완료 건의 10%(`CANCEL_EVERY=10`)를 취소해 `REFUND_PENDING → REFUNDED` 경로를 동시 검증 (`204`)

세부 파라미터 근거:

| 파라미터 | 설정값 | 선택 이유 |
| --- | --- | --- |
| `POLL_INTERVAL_SEC` | `0.02` (20ms) | `slots=8/16`처럼 대기가 짧은 구간에서 긴 폴링 간격(예: 200ms)이 `wait_to_admit` p95를 인위적으로 부풀리지 않도록 짧게 잡았다. 반대로 지연 없는 연속 루프는 클라이언트 스핀이 되므로 20ms 간격을 뒀다. |
| `MAX_POLLS` | `250` (약 5초) | 비정상 정체 시 VU가 무한 대기하지 않도록 상한을 두고, 초과 시 `DELETE /payment-queue`로 명시 이탈해 슬롯 누수를 방지했다. |
| `429` 처리 | `queue_full_rate` 별도 집계 + `sleep(0.05)` | 정원 초과(`429`)는 장애(`5xx`)가 아닌 의도된 백프레셔이므로 오류율(`join_errors`)과 분리했다. 429 직후 즉시 재요청 스핀이 정상 VU의 CPU를 잠식하지 않도록 50ms 백오프를 뒀다. |
| `CANCEL_EVERY` | `10` (10%) | 정상 결제 부하와 동시에 환불 워커(`RefundWorker`)와 `mock_pg_refunds` 멱등성이 밀리지 않는지 확인하기 위한 혼합 비율이다. |
| `reveal.enabled` / `outbox.relay.enabled` | `false` / `true` | 결제·대기열·환불 지표에 집중하기 위해 미관련 공개 스케줄러를 끄고, 결제 확정·취소 이벤트 발행(`OutboxRelay`)은 실제 경로 그대로 유지했다. |

### 2.2 실행 스택 선택 — Gateway 경유 3개 서비스 + 격리 Docker

- **Gateway(`18080`) + Auth(`18082`) + Sealed(`18081`)**: `sealed-service` 단독 호출 대신 실제 Gateway 라우팅, Auth JWKS 검증, `Authorization`/`Admission-Token`/`Idempotency-Key` 헤더 전달 비용까지 포함했다. [M2 로컬 재측정](../m2-local-2026-12-27.md)과 같은 18080 포트·구조로 비교할 수 있다.
- **격리 컨테이너 (`15432` PG17, `16379` Redis8, `19092` Redpanda v24.2.7)**: 로컬 개발용 볼륨·포트를 건드리지 않기 위해 별도 포트에 일회성 컨테이너를 띄우고 종료 시 정리했다.
- **WSL2 시계 고정**: Windows 호스트와 WSL2 간 `systemd-timesyncd`·`hv_utils` 충돌로 ±30초 시계 점프가 관측되어, 측정 구간 동안만 `systemd-timesyncd`를 중지하고 호스트 RTC에 맞춘 뒤 종료 시 복원했다. DB `clock_timestamp()`와 Redis `TIME` 기반 만료 계산이 시계 점프로 왜곡되는 일을 막기 위한 조치다.

### 2.3 비교 조건 선택 — `slots=1` 기준 vs `slots=8, 16` 후보

| 구분 | `slots` | `capacity` | 설계 의도 |
| --- | ---: | ---: | --- |
| **기준 (`baseline_s1_c100`)** | `1` | `100` | 현재 코드 기본값. 동시 결제 1건 직렬 처리의 TPS 상한과 대기 폴링 증폭을 측정하는 기준선이다. |
| **후보 1 (`cand_s8_c200`)** | `8` | `200` | `sealed-service` 기본 HikariCP 커넥션 풀(`10`) **아래**에 위치한다. DB 커넥션 풀 포화 직전의 처리량·지연 균형을 확인한다. |
| **후보 2 (`cand_s16_c200`)** | `16` | `200` | 기본 HikariCP 커넥션 풀(`10`) **위**에 위치한다. 동시 슬롯을 풀 크기 이상으로 열었을 때 처리량 이득과 DB 커넥션 대기(결제 p95 상승) 변곡점을 비교한다. |

- **`capacity=200` 설정 이유**: 최대 부하가 60 VU이므로 후보군에서 429 거절이 개입하지 않게 여유를 두고 순수하게 `slots` 변화의 영향만 비교했다(429 스파이크 내성은 별도 100+ VU 시나리오 대상).
- **부하 단계 (`10 / 30 / 60 VU`, 각 30초) + 워밍업 (`5 VU`, 5초)**:
  - 각 설정 기동 직후 5초 워밍업을 돌리고 DB(`TRUNCATE`)와 Redis(`FLUSHALL`)를 초기화해, 첫 설정이 JVM JIT 워밍업 때문에 불리해지는 편향을 줄였다.
  - `10 VU`(저경합, `slots=16`에서 무대기) → `30 VU`(중경합, 포화 근접) → `60 VU`(고경합, 폴링과 DB 풀 경합 노출) 3단계로 스케일링 곡선을 확인했다.

### 2.4 함께 관측한 정합성·자원 지표

부하 중 성능뿐 아니라 M3-3 불변식이 유지되는지 확인하기 위해 설정 종료 6.5초 뒤(환불 워커 1회 이상 추가 실행) 아래 항목을 함께 집계했다.

- **결제 정합성**: 선물별 비실패 결제 중복 건수(`dupNonFailed`), 상태별 건수(`PAID` / `REFUNDED` / `REFUND_PENDING`), `mock_pg_refunds` 행 수
- **슬롯 누수**: Redis `active`/`waiting` 잔여 건수, DB `payment_admissions` 미소비 유효 행 수
- **자원 표본**: 단계 직후 `docker stats --no-stream`(PG·Redis·Redpanda CPU/메모리) 및 PostgreSQL `pg_stat_activity`(전체/활성/Lock 대기 연결 수)

## 3. 실측 결과 요약

실행 환경: Windows JDK 17.0.16, k6 v2.4.0, WSL2 Docker(PG17·Redis8·Redpanda v24.2.7). 원본 결과는 로컬 `build/m33bench/results.json`에 저장했다(`build/`는 정리 시 삭제될 수 있다).

| 설정 | VU | 완료 결제 TPS | 대기→입장 p95 (ms) | 결제 p95 (ms) | 전체 HTTP TPS | 폴링 건수 | 오류율 (`join`/`poll`/`pay`) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 기준 `slots=1, cap=100` | 10 | 37.0 | 291.0 | 22.4 | 487.5 | 11,267 | 0 / 0 / 0 |
| 기준 `slots=1, cap=100` | 30 | 37.6 | 842.0 | 19.2 | 1,313.9 | 36,830 | 0 / 0 / 0 |
| 기준 `slots=1, cap=100` | 60 | 33.3 | 1,895.0 | 23.0 | 2,377.9 | 72,145 | 0 / 0 / 0 |
| 후보 `slots=8, cap=200` | 10 | 214.7 | 36.0 | 26.7 | 754.9 | 2,680 | 0.015% / 0 / 0 |
| 후보 `slots=8, cap=200` | 30 | 232.6 | 119.0 | 33.2 | 1,499.4 | 23,454 | 0 / 0 / 0 |
| 후보 `slots=8, cap=200` | 60 | 126.0 | 806.1 | 65.8 | 1,887.3 | 45,500 | 0 / 0.007% / 0 |
| 후보 `slots=16, cap=200` | 10 | 232.0 | 21.0 | 30.0 | 719.2 | 0 | 0 / 0 / 0 |
| 후보 `slots=16, cap=200` | 30 | 255.7 | 88.0 | 61.8 | 1,043.7 | 7,549 | 0.013% / 0.013% / 0 |
| 후보 `slots=16, cap=200` | 60 | 200.1 | 294.0 | 70.4 | 1,646.2 | 30,976 | 0 / 0.006% / 0 |

- **정합성**: 총 40,625건 완료 결제에서 `dupNonFailed = 0`, `create`/`pay`/`cancel` 오류율 `0%`, 429 `0건`.
- **자원 표본 (60 VU 직후)**: PG CPU `1.98% → 11.52% / 20.37%`(메모리 `141~186 MiB`), Redis CPU `0.12~0.19%`(메모리 `9.8~12 MiB`), PG 연결 수 `11`(HikariCP 기본 10 + 측정 세션 1).

## 4. 관측된 병목과 이슈

1. **동시 입장권 등록 경합 오류 (`slots=8` 4건, `slots=16` 4건)**:
   - 승급 스레드와 호출자 폴링 스레드가 동일 `(gift_id, token)`에 대해 `PaymentQueue.register()`를 동시에 호출할 때 `payment_admissions`의 `token UNIQUE` 충돌 또는 경합으로 `join`/`poll`에서 희귀 오류(0.006~0.015%)가 발생했고, 그 결과 부하 종료 후 미소비 입장권(`1~2건`)과 잔여 Redis 활성 슬롯(`1건`)이 남았다(30초 TTL 후 만료 회수).
2. **60 VU에서 폴링 DB 조회와 HikariCP 기본 풀(10) 경합**:
   - `GET /payment-queue`가 매 폴링마다 `checkOwner` DB 조회를 수행한다. 60 VU에서 `slots=8`은 45,500건의 폴링이 10개 DB 커넥션을 점유하면서 `paidTps`가 `232.6 → 126.0`으로 급락했다. `slots=16`은 폴링이 줄어 `200.1 TPS`를 유지했지만 동시 결제 16건이 풀(10)을 경합해 결제 p95가 `70.4 ms`까지 상승했다.
3. **`RefundWorker` 처리 상한 초과 (`slots=16`에서 `REFUND_PENDING` 395건 잔류)**:
   - 기본 설정(`interval-ms=5000, batch-size=100`)의 처리 상한은 초당 20건이다. `slots=16`에서는 취소율이 약 23건/초에 달해 종료 6.5초 뒤에도 395건이 미소진 상태로 남았다(`slots=1` 0건, `slots=8` 0건).

## 5. 한계와 후속 실험 조건

- **측정 한계**: 단일 PC에서 k6·JVM 3개·Docker 컨테이너 3개를 함께 실행했고, 각 부하 단계가 30초로 짧아 장기 메모리/GC 추이나 다중 인스턴스 경합은 포함하지 않았다. 외부 실 PG 지연 대신 로컬 `MockPgAdapter(APPROVE)`를 사용했고, `capacity` 초과(`429`) 스파이크 구간도 이번 실행에는 포함하지 않았다.
- **후속 권장 실험**:
  1. `PaymentQueue.register()` 동시 등록 경합을 TDD로 수정해 `join`/`poll` 오류율 `0%`와 잔여 슬롯 `0건` 확보
  2. 수정 후 `slots=16` 기준에서 HikariCP 풀 크기(`10` vs `20`) 및 `RefundWorker` 주기(`5000ms` vs `1000ms`)를 동일 스크립트로 재비교
  3. 정원 초과(`capacity < VU`) 스파이크 시나리오로 `429` 응답 지연과 정합성 별도 검증

## 6. `PaymentQueue.register()` 동시 등록 경합 수정 후 재측정 (2026-12-28 KST)

### 6.1 원인 및 수정 내역

- **원인**: 승급 스레드(`promote()`)와 호출자 폴링 스레드(`enter()`)가 동일 `(gift_id, token)`에 대해 `PaymentQueue.register()`를 동시에 실행할 때, 기존 SQL의 `ON CONFLICT(gift_id) DO UPDATE`는 `payment_admissions_pkey(gift_id)`만 충돌 대상으로 삼고 `payment_admissions_token_key(token)` UNIQUE 제약 충돌을 처리하지 못했다. 이로 인해 후발 스레드가 `DuplicateKeyException(23505)`을 만나 `catch (DataAccessException)`에서 해당 토큰의 Redis 슬롯을 해제하고 `503 QUEUE_UNAVAILABLE`를 반환했으며, 오류로 중단된 VU의 선물은 미소비 입장권(`1~2건`) 및 잔여 Redis 슬롯(`1건`)으로 남았다.
- **수정**: [PaymentQueue.java](../../sealed-service/src/main/java/com/roqhrcl/sealed/payment/PaymentQueue.java)의 `register()`를 `persistAdmission()`으로 분리해 다음 순서로 DB 멱등 등록을 수행한다(Flyway V14 스키마 및 프로덕션 기본 설정 미변경, HikariCP/폴링/RefundWorker는 M4 범위로 미변경).
  1. `INSERT ... ON CONFLICT DO NOTHING`으로 `gift_id`·`token` 모든 유니크 충돌을 예외 없이 흡수한다.
  2. `inserted == 0`이고 `registered(gift, token)`(`consumed OR expires_at > clock_timestamp()`)가 아직 거짓이면, 소비되었거나 만료된 이전 토큰을 교체하는 조건부 `UPDATE`(`WHERE gift_id=? AND token <> ? AND (consumed OR expires_at<=clock_timestamp()) AND EXISTS(...)`)를 실행하고, 동시 삭제 경합 시 `INSERT ... ON CONFLICT DO NOTHING`을 1회 재시도한다.
  3. 이미 동일 `(gift_id, token)`이 등록되었거나(`consumed=false` 유효 또는 진행 중 결제로 `consumed=true`) 등록에 성공한 경우 Redis 슬롯을 조기 해제하지 않는다.
- **TDD 검증**: [PaymentApiTest.java](../../sealed-service/src/test/java/com/roqhrcl/sealed/PaymentApiTest.java)에 `concurrentRegisterForSameAdmissionSucceedsWithoutLeakingSlot`을 먼저 추가해 Red(`expected: 200 but was: 503`, 1건 실패)를 확인하고, 수정 후 Green(1건 통과)을 확인했다. 리팩토링 후 재진입·소비 후 지연 등록 회귀 테스트(`concurrentReregisterAndLateRegisterPreserveActiveSlot`)를 추가해 `:sealed-service:test`(84건)·`:gateway:test`(5건) 총 89건 통과, 실패·오류·생략 0건을 확인했다.

### 6.2 동일 시나리오 재측정 전/후 비교 (`cand_s8_c200`, `cand_s16_c200`)

동일 환경(Windows JDK 17.0.16, k6 v2.4.0, WSL2 Docker PG17·Redis8·Redpanda v24.2.7, 시계 고정 후 복원, Gateway `18080` + Auth `18082` + Sealed `18081`), 동일 스크립트([load.js](load.js)), 동일 워밍업(5 VU 5초 + DB/Redis 초기화) 및 `10 / 30 / 60 VU` 각 30초 시나리오로 재측정했다. 재측정 결과 원본은 로컬 `build/m33bench/results-after-fix.json`에 저장했다(수정 전 `build/m33bench/results.json` 보존).

| 설정 | VU | 완료 결제 TPS (전 → 후) | 대기→입장 p95 ms (전 → 후) | 결제 p95 ms (전 → 후) | 오류율 `join`/`poll`/`pay` (전 → 후) | 종료 직후 Redis `active` (전 → 후) |
| --- | ---: | --- | --- | --- | --- | --- |
| 후보 `slots=8, cap=200` | 10 | 214.7 → 192.6 | 36.0 → 38.0 | 26.7 → 39.2 | 0.015% / 0 / 0 → **0 / 0 / 0** | 0 → **0** |
| 후보 `slots=8, cap=200` | 30 | 232.6 → 203.0 | 119.0 → 138.0 | 33.2 → 38.7 | 0 / 0 / 0 → **0 / 0 / 0** | 0 → **0** |
| 후보 `slots=8, cap=200` | 60 | 126.0 → 160.0 | 806.1 → 383.0 | 65.8 → 47.3 | 0 / 0.007% / 0 → **0 / 0 / 0** | 2 → **0** |
| 후보 `slots=16, cap=200` | 10 | 232.0 → 237.5 | 21.0 → 20.0 | 30.0 → 28.9 | 0 / 0 / 0 → **0 / 0 / 0** | 0 → **0** |
| 후보 `slots=16, cap=200` | 30 | 255.7 → 265.0 | 88.0 → 81.0 | 61.8 → 60.1 | 0.013% / 0.013% / 0 → **0 / 0 / 0** | 1 → **0** |
| 후보 `slots=16, cap=200` | 60 | 200.1 → 246.9 | 294.0 → 217.0 | 70.4 → 58.9 | 0 / 0.006% / 0 → **0 / 0 / 0** | 2 → **0** |

### 6.3 정합성·잔여 슬롯·자원 지표 비교 (종료 6.5초 후 드레인 집계)

| 항목 | `cand_s8_c200` (전 → 후) | `cand_s16_c200` (전 → 후) |
| --- | --- | --- |
| 총 완료 결제 건수 | 17,289 → 16,738 (`PAID=15,063, REFUNDED=1,675`) | 20,702 → 22,552 (`PAID=20,296, REFUNDED=1,661, REFUND_PENDING=595`) |
| `create`/`join`/`poll`/`pay`/`cancel` 오류 건수 | 4건 → **0건 (0%)** | 4건 → **0건 (0%)** |
| 중복 비실패 결제(`dupNonFailed`) | 0 → **0** | 0 → **0** |
| 종료 6.5초 후 Redis `active` / `waiting` | 1 / 0 → **0 / 0** | 1 / 0 → **0 / 0** |
| 종료 6.5초 후 미소비 입장권(`unconsumedAdmissions`, 전체 포함) | 2 → **0 (전체 0)** | 1 → **0 (전체 0)** |
| 60 VU 자원 표본 (PG CPU/메모리, Redis CPU/메모리, PG 연결) | PG 11.52%→11.88% (174→139 MiB), Redis 0.19%→0.17%, 연결 11 | PG 20.37%→18.41% (186→155 MiB), Redis 0.17%→0.14%, 연결 11 |

- **결론**: 총 39,290건 완료 결제에서 `join`/`poll`/`pay` 및 전체 오류율 **0%**, `dupNonFailed` **0건**, 단계 종료 직후 및 드레인 후 잔여 Redis 슬롯·미소비 입장권 **0건**으로 1번 경합 결함이 해소됐다. 60 VU에서는 오류·슬롯 누수 제거 효과로 처리량과 대기 지연도 함께 개선됐다(`slots=8`: 126.0→160.0 TPS, `slots=16`: 200.1→246.9 TPS). 2번(HikariCP/폴링 경합)과 3번(`RefundWorker` 기본 20건/초 상한 초과로 `slots=16`에서 `REFUND_PENDING=595` 잔류)은 의도대로 미변경했으며 M4에서 다룬다.
