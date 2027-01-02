# M5 채팅 백엔드 k6 부하 테스트 설계 및 실측 결과

2027-01-01 KST · 측정 기준 커밋 `5505ece96e7a841e353a666ca89ef69f846b98bc` (`feat/m5-chat-backend`) · 기존 소스 코드·Flyway(V1~V16)·성능 기본값 무변경

## 1. 목적 및 핵심 가설

M5 채팅 백엔드(`REST 쓰기·ACK·복구` + `STOMP 실시간 push` + `Redis Pub/Sub`)의 실제 병목 지점과 고부하 정합성을 k6로 실측한다.

1. **Hot Room 병목 가설 (S1)**: 방 1개에 쓰기가 집중되면 `SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE` 행 락 직렬화로 인해 어느 VU/TPS에서 처리량이 포화되고 `p95`/`p99` 지연이 급등하는지 측정한다.
2. **Multi Room 병렬화 대조 (S2)**: 서로 다른 50개 방에 쓰기를 분산하면 방별 행 락이 독립적으로 동작해 Hot Room 대비 처리량과 지연이 얼마나 개선되는지 동일 조건(10 / 50 / 100 VU × 30s)으로 비교한다.
3. **고부하 멱등성·순서·복구 정합성 (S3)**: 20% 중복 `clientMsgId` 재전송과 실시간 `GET ?afterSeq=` 조회를 섞은 50 VU 부하에서도 `COUNT(*) == MAX(seq) == last_seq`, 중복 `(room_id, seq)` 0건, 중복 `(room_id, sender_id, client_msg_id)` 0건, `afterSeq` 누락·역순 0건이 유지되는지 검증한다.
4. **STOMP 실시간 수신 지연 (S4)**: Gateway(`/ws/chat`)를 경유한 10개 동시 STOMP 세션이 `REST POST → DB 커밋 → Redis Pub/Sub → SimpMessagingTemplate → STOMP MESSAGE` 경로로 수신할 때의 전달률과 종단 간 push 지연(`p50`/`p95`/`p99`)을 측정한다.

## 2. 로컬 실행 환경

| 항목 | 구성 |
| --- | --- |
| 호스트 OS / CPU / RAM | Windows 11 Pro · AMD Ryzen 7 5700X3D (8C / 16T) · 31.9 GB RAM |
| 런타임 / 부하 도구 | Azul Zulu JDK 17.0.16 · `k6 v2.4.0 (windows/amd64)` |
| 인프라 컨테이너 | WSL2 Docker (`DOCKER_HOST=tcp://127.0.0.1:2375`) · PostgreSQL 17 (`postgres:17-alpine`, `max_connections=200`) · Redis 8 (`redis:8`) |
| 서비스 토폴로지 | **단일 인스턴스** 구성: `gateway` (`18080`) → `sealed-service` (`18081`) + `auth-service` (`18082`, `demo` 프로필, 임시 RSA-2048 키로 실제 RS256 JWT 발급·JWKS 검증) |
| `sealed-service` DB 풀 | 프로덕션 기본값 유지 (`spring.datasource.hikari.maximum-pool-size=20`) |
| 격리 조건 | 채팅 경로 외 무관 스케줄러(`outbox.relay`, `reveal`, `payment.refund`, `payment.reconcile`, `payment.queue.enabled-sweep`)만 비활성화. 측정 전 5 VU × 5s 워밍업 및 DB/Redis 초기화 후 각 시나리오 실행. 측정 중 WSL2 시계를 호스트 UTC에 동기화 후 복원. |
| 원본 결과 파일 | 로컬 `build/m5chatbench/results.json` (`build/`는 git 미추적) |

## 3. 시나리오 구성

| 시나리오 | 스크립트 | 내용 | 부하 조건 |
| --- | --- | --- | --- |
| **S1: Hot Room** | [hot-room.js](hot-room.js) | 방 1개에 참여자 2명(`sender`/`recipient` 번갈아 사용)이 집중 쓰기 | 10 / 50 / 100 VU × 30s (단계별 메시지 테이블 초기화) |
| **S2: Multi Room** | [multi-room.js](multi-room.js) | 서로 다른 방 50개에 라운드로빈 분산 쓰기 | 10 / 50 / 100 VU × 30s (S1과 동일 조건) |
| **S3: 멱등성 + 복구** | [idempotency-recovery.js](idempotency-recovery.js) | 방 10개에 20% 중복 `clientMsgId` 재전송(기존 `id`/`seq` 일치 검증) + 10회마다 실시간 `GET ?afterSeq=` 연속성 검증 + 종료 후 방별 중간 구간(`floor(maxSeq/2)` → `maxSeq`) 전체 커서 스캔 | 50 VU × 30s |
| **S4: STOMP 수신 지연** | [stomp-latency.js](stomp-latency.js) | Gateway `/ws/chat` STOMP 구독 세션 10개(발신자 5 + 수신자 5) 유지 + REST 퍼블리셔 4 VU가 50ms 간격으로 전송하며 `Date.now() - sentAt` 측정 | 구독 10 VU + 발행 4 VU × 20s |

## 4. 실측 결과

### 4.1 S1 (Hot Room) vs S2 (Multi Room 50개) 비교

| 시나리오 | 방 수 | VU | 실제 시간 (s) | 완료 건수 | **TPS** | 오류율 | **p50 (ms)** | **p95 (ms)** | **p99 (ms)** | max (ms) | `gap` / `dupSeq` / `dupClientMsg` |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| **S1 Hot Room** | 1 | 10 | 30.03 | 9,903 | **329.8** | 0.00% | 32.28 | 42.14 | 55.67 | 136.54 | **0 / 0 / 0** |
| **S1 Hot Room** | 1 | 50 | 30.15 | 9,893 | **328.1** | 0.00% | 100.12 | 279.80 | 1,428.83 | 7,607.26 | **0 / 0 / 0** |
| **S1 Hot Room** | 1 | 100 | 30.31 | 9,922 | **327.4** | 0.00% | 252.99 | 440.60 | 1,478.08 | 10,935.81 | **0 / 0 / 0** |
| **S2 Multi Room** | 50 | 10 | 30.01 | 33,654 | **1,121.5** | 0.00% | 8.27 | 12.28 | 15.30 | 44.87 | **0 / 0 / 0** |
| **S2 Multi Room** | 50 | 50 | 30.02 | 46,131 | **1,536.5** | 0.00% | 31.77 | 44.47 | 53.93 | 90.39 | **0 / 0 / 0** |
| **S2 Multi Room** | 50 | 100 | 30.06 | 45,870 | **1,526.2** | 0.00% | 64.59 | 109.51 | 121.80 | 232.88 | **0 / 0 / 0** |

- **Multi Room vs Hot Room 개선 폭**:
  - 10 VU: TPS **3.40배** (`329.8 → 1,121.5`), `p95` **-70.9%** (`42.14 → 12.28ms`), `p99` **-72.5%** (`55.67 → 15.30ms`)
  - 50 VU: TPS **4.68배** (`328.1 → 1,536.5`), `p95` **-84.1%** (`279.80 → 44.47ms`), `p99` **-96.2%** (`1,428.83 → 53.93ms`)
  - 100 VU: TPS **4.66배** (`327.4 → 1,526.2`), `p95` **-75.1%** (`440.60 → 109.51ms`), `p99` **-91.8%** (`1,478.08 → 121.80ms`)

### 4.2 S3: 멱등성(20% 중복 재전송) + `afterSeq` 복구 혼재 (10개 방, 50 VU × 30.03s)

| 요청 유형 | 건수 | TPS | 오류율 | p50 (ms) | p95 (ms) | p99 (ms) | max (ms) | 비고 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 신규 메시지 쓰기 (`fresh`) | 34,243 | 1,140.4 | **0.00%** | 32.89 | 56.36 | 76.52 | 223.84 | DB 저장 행 수와 100% 일치 |
| 중복 `clientMsgId` 재전송 (`dup`) | 8,679 | 289.0 | **0.00%** | 22.13 | 34.78 | 42.82 | 78.95 | 8,679건 전원 기존 `id`·`seq` 일치, fast-path 조회로 락 회피 |
| 실시간 `GET ?afterSeq=` 복구 (`recover`) | 3,409 | 113.5 | **0.00%** | 22.40 | 34.23 | 44.70 | 75.40 | 동시 쓰기 중에도 누락·역순 0건 |
| **합계 (전체 HTTP)** | **46,331** | **1,543.0** | **0.00%** | — | — | — | — | 쓰기 합계 1,429.4 TPS |

- **사후 `afterSeq` 중간 구간 전체 복구 검증**: 부하 종료 후 10개 방 모두에서 `afterSeq = floor(maxSeq / 2)`부터 `limit=100`으로 `maxSeq`까지 커서 페이지네이션을 수행해 총 **17,125건**을 검사한 결과 **누락·중복·역순 0건**을 확인했다.

### 4.3 S4: STOMP 실시간 수신 지연 (Gateway `/ws/chat`, 구독 10 VU + 발행 4 VU × 20s)

| 항목 | 실측 수치 |
| --- | --- |
| STOMP 연결 성공 세션 | **10 / 10** (`sender` 5세션 + `recipient` 5세션) |
| REST 전송 건수 (`POST /messages`) | **1,415건** (오류율 `0.00%`, `p50=6.11ms`, `p95=7.77ms`, `p99=8.82ms`, `max=21.84ms`) |
| STOMP 수신 프레임 수 | **14,150 / 14,150** (**전달률 100.0%**, 유실 0건, STOMP 오류율 `0.00%`) |
| **STOMP 종단 간 Push 지연** (`REST 시작 → STOMP 수신`) | **`p50 = 6.00ms` · `p95 = 8.00ms` · `p99 = 9.00ms` · `max = 23.00ms`** |

### 4.4 DB 정합성 검증 ([verify.sql](verify.sql)) 및 자원 표본

전 시나리오 합계 **191,031건** 신규 메시지(+ 8,679건 중복 재전송) 검증 결과:

| 시나리오 / 단계 | `total_rooms` | `total_messages` | `rooms_with_seq_gap_or_mismatch` | `dup_room_seq_groups` | `dup_client_msg_id_groups` | PG 메모리 / 연결 수 | Redis 메모리 |
| --- | ---: | ---: | ---: | ---: | ---: | --- | --- |
| S1 Hot 10 / 50 / 100 VU | 1 / 1 / 1 | 9,903 / 9,893 / 9,922 | **0 / 0 / 0** | **0 / 0 / 0** | **0 / 0 / 0** | 145~155 MiB / 21 | 11.5 MiB |
| S2 Multi 10 / 50 / 100 VU | 50 / 50 / 50 | 33,654 / 46,131 / 45,870 | **0 / 0 / 0** | **0 / 0 / 0** | **0 / 0 / 0** | 162~167 MiB / 21 | 14.1 MiB |
| S3 Idemp+Rec 50 VU | 10 | 34,243 | **0** | **0** | **0** | 169 MiB / 21 | 14.5 MiB |
| S4 STOMP 10 sub + 4 pub | 1 | 1,415 | **0** | **0** | **0** | 169 MiB / 21 | 14.6 MiB |

> [!NOTE]
> `docker stats --no-stream` 표본은 각 k6 단계 종료 직후에 수집해 컨테이너 CPU는 유휴 구간 값(`0.01~0.12%`)만 찍혔으므로 피크 CPU는 미측정으로 둔다. 메모리 점유와 PostgreSQL 연결 수(`21` = HikariCP 풀 `20` + 측정 세션 `1`)는 할당된 실측값이다.

## 5. 병목 원인 해석

1. **Hot Room(S1)의 천장은 ~328 TPS — 원인은 단일 `chat_rooms` 행 락 직렬화**:
   - `ChatService.sendMessage`는 `SELECT id FROM chat_rooms WHERE id = ? FOR UPDATE`로 방 단위 쓰기를 직렬화한 뒤 `UPDATE chat_rooms SET last_seq = last_seq + 1 RETURNING last_seq`와 `INSERT INTO chat_messages`를 커밋한다.
   - 로컬 단일 인스턴스·Gateway 경유 경로에서 1건의 직렬 트랜잭션이 약 **3.0ms**를 소요하므로, 방 1개에 10 VU만 붙어도 이미 이론 상한(**~330 TPS**)에 도달한다.
   - 50 VU·100 VU로 부하를 올려도 처리량은 `329.8 → 328.1 → 327.4 TPS`로 평탄하게 유지되고, 대신 20개 HikariCP 커넥션이 모두 같은 1개 행 락을 기다리는 convoy 효과가 발생해 `p95`가 `42ms → 280ms → 441ms`, `p99`가 `56ms → 1,429ms → 1,478ms`로 튀었다.
   - Sealed 채팅은 선물 참여자 **1:1(2명)** 도메인이므로 실제 트래픽에서 단일 방 330 msg/s 폭주가 발생할 가능성은 낮지만, 만약 수백 명이 동시에 쓰는 오픈채팅으로 확장한다면 `chat_rooms` 행 락 직렬화가 정확히 ~330 TPS 상한임을 실측으로 확인했다.
2. **Multi Room(S2)은 4.68배 처리량 확보 — 50 VU 이후 포화 원인은 HikariCP(20)와 단일 호스트 자원**:
   - 50개 방으로 분산하면 행 락 경합이 사라져 50 VU에서 **1,536.5 TPS**, `p99` **53.93ms**(-96.2%)까지 확장된다.
   - 50 VU → 100 VU에서 TPS가 `1,536.5 → 1,526.2`로 포화되고 응답 지연만 거의 2배(`p50 31.8 → 64.6ms`, `p95 44.5 → 109.5ms`)로 늘어나는 전형적인 커넥션 풀(`HikariCP=20`)·단일 호스트(Gateway+Sealed+PG+Redis+k6 공존) 포화 패턴을 보였다.
3. **멱등 재전송 fast-path 효과 및 `FOR UPDATE`의 동시 읽기 일관성 (S3)**:
   - 중복 `clientMsgId` 재전송은 `lockRoom` 이전의 `findByIdempotencyKey` fast-path에서 즉시 기존 행을 반환하므로, 신규 쓰기 대비 `p95`가 **38.3% 더 빨랐다**(`56.36 → 34.78ms`) 동시에 `last_seq` 갭도 0건을 유지했다.
   - 실시간 동시 쓰기 중 3,409회 실행한 `GET ?afterSeq=`에서도 단 한 번도 일시적 갭이나 역순이 관측되지 않았다(`FOR UPDATE` 직렬화로 인해 `seq=k+1`이 `seq=k`보다 먼저 커밋될 수 없기 때문).
4. **STOMP 실시간 팬아웃 지연은 1~2ms 수준 (S4)**:
   - REST 쓰기 완료 자체가 `p50=6.11ms / p95=7.77ms`이고, REST 시작부터 Gateway WebSocket을 거쳐 10개 STOMP 구독자까지 프레임이 도착하는 전체 종단 간 지연이 `p50=6.00ms / p95=8.00ms / p99=9.00ms`(100% 전달)로 측정되어, DB 커밋 이후 `Redis Pub/Sub → SimpMessagingTemplate → Gateway WS` 팬아웃 오버헤드가 수 밀리초 이내임을 확인했다.

## 6. 미검증 범위

- 실제 **다중 `sealed-service` 인스턴스**(2대 이상) 간 Redis Pub/Sub 크로스 인스턴스 STOMP 팬아웃 실측 (이번 테스트는 단일 인스턴스 + 실제 Redis Pub/Sub 경유)
- 부하 진행 중 실시간 컨테이너 피크 CPU 및 JVM GC/힙 프로파일링 (`docker stats`는 단계 직후 표본만 수집)
- 100 VU 이상 장기 지속(10분+) 부하 및 Redis/DB 장애 주입 중 복구 시나리오

## 7. 재현 방법

1. **사전 준비**: JAR 빌드(`.\gradlew.bat :auth-service:bootJar :sealed-service:bootJar :gateway:bootJar`), WSL2 Docker 엔진(`DOCKER_HOST=tcp://127.0.0.1:2375`) 및 `k6` 설치.
2. **인프라 및 서비스 기동**:
   - PostgreSQL 17(`auth_db`, `sealed_db` 생성)과 Redis 8 실행
   - `auth-service`(`--spring.profiles.active=demo`, 임시 RSA 키 주입, 포트 `18082`), `sealed-service`(포트 `18081`), `gateway`(포트 `18080`, `SEALED_WS_URI=ws://127.0.0.1:18081`) 기동
3. **토큰 발급 및 방 생성**:
   - `POST http://127.0.0.1:18080/api/auth/demo-login` (`{"account":"sender"}`, `{"account":"recipient"}`)으로 JWT 획득
   - `POST /api/sealeds` + `POST /api/gifts/{giftId}/chat/room`으로 테스트용 방(S1: 1개, S2: 50개, S3: 10개, S4: 1개) 생성
4. **k6 실행 예시 (PowerShell)**:
   ```powershell
   # S1 Hot Room (10 / 50 / 100 VU)
   k6 run -e BASE_URL=http://127.0.0.1:18080 -e SENDER_TOKEN=$SENDER -e RECIPIENT_TOKEN=$RECIPIENT -e ROOM_ID=1 -e VUS=50 -e DURATION=30s docs/m5-chat-bench/hot-room.js

   # S2 Multi Room (50 rooms)
   k6 run -e BASE_URL=http://127.0.0.1:18080 -e SENDER_TOKEN=$SENDER -e RECIPIENT_TOKEN=$RECIPIENT -e ROOM_IDS="1,2,...,50" -e VUS=50 -e DURATION=30s docs/m5-chat-bench/multi-room.js

   # S3 Idempotency (20% dup) + afterSeq Recovery
   k6 run -e BASE_URL=http://127.0.0.1:18080 -e SENDER_TOKEN=$SENDER -e RECIPIENT_TOKEN=$RECIPIENT -e ROOM_IDS="1,2,...,10" -e DUP_RATE=0.2 -e VUS=50 -e DURATION=30s docs/m5-chat-bench/idempotency-recovery.js

   # S4 STOMP Push Latency
   k6 run -e BASE_URL=http://127.0.0.1:18080 -e WS_URL=ws://127.0.0.1:18080/ws/chat -e SENDER_TOKEN=$SENDER -e RECIPIENT_TOKEN=$RECIPIENT -e ROOM_ID=1 -e SUB_VUS=10 -e PUB_VUS=4 -e PUB_DURATION_SEC=20 docs/m5-chat-bench/stomp-latency.js
   ```
5. **DB 정합성 검증**:
   ```bash
   psql -U <user> -d sealed_db -f docs/m5-chat-bench/verify.sql
   ```
